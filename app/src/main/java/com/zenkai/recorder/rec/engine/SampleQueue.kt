package com.zenkai.recorder.rec.engine

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Bounded, thread-safe FIFO queue decoupling MediaCodec output callbacks from disk I/O and fd.sync().
 *
 * Backpressure policy when full:
 * - Audio samples are never dropped (small bandwidth, dropping causes audible glitches/desync).
 * - Video non-keyframes are dropped first (oldest first) to preserve GOP continuity and audio sync.
 * - Video keyframes are only dropped if no non-keyframe video sample exists in the queue.
 * - Overflow callbacks are rate-limited so a burst never spams the caller.
 */
internal class SampleQueue(
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxItems: Int = DEFAULT_MAX_ITEMS,
    private val overflowIntervalMs: Long = 3_000L,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onOverflow: (() -> Unit)? = null,
) {
    companion object {
        const val DEFAULT_MAX_BYTES = 32L shl 20 // 32 MiB
        const val DEFAULT_MAX_ITEMS = 512
    }

    class Item(
        val kind: Int,
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int,
        val isVideo: Boolean,
        val isKeyFrame: Boolean,
    )

    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val queue = ArrayDeque<Item>()
    private var closed = false
    private var currentBytes = 0L
    private var lastOverflowAt = Long.MIN_VALUE

    @Volatile var droppedVideoSamples = 0L
        private set
    @Volatile var droppedAudioSamples = 0L
        private set
    @Volatile var peakBytes = 0L
        private set

    val sizeBytes: Long get() = lock.withLock { currentBytes }
    val sizeItems: Int get() = lock.withLock { queue.size }

    /**
     * Enqueues a sample without blocking on disk I/O while strictly enforcing [maxBytes] and [maxItems].
     * Returns true if enqueued, false if the queue is closed or the sample itself had to be dropped.
     */
    fun offer(item: Item): Boolean {
        var notifyOverflow = false
        val accepted = lock.withLock {
            if (closed) return false
            val itemSize = item.data.size.toLong()
            // Never allow a single pathological sample to breach the hard memory ceiling.
            if (itemSize > maxBytes || maxItems <= 0) {
                if (item.isVideo) droppedVideoSamples++ else droppedAudioSamples++
                notifyOverflow = true
                return@withLock false
            }
            while ((currentBytes + itemSize > maxBytes || queue.size >= maxItems) && queue.isNotEmpty()) {
                val victimIdx = findDropIndex(allowKeyFrame = !item.isVideo || item.isKeyFrame, allowAudio = false)
                if (victimIdx < 0) break
                val removed = queue.removeAt(victimIdx)
                currentBytes -= removed.data.size.toLong()
                droppedVideoSamples++
                notifyOverflow = true
            }
            if (item.isVideo && (currentBytes + itemSize > maxBytes || queue.size >= maxItems)) {
                // Still no room even after evicting older video samples: drop incoming non-keyframe first.
                if (!item.isKeyFrame) {
                    droppedVideoSamples++
                    notifyOverflow = true
                    return@withLock false
                }
            }
            // Hard ceiling fallback: if only audio remains and queue is still full (e.g. stalled storage),
            // evict oldest audio samples so memory and item count never exceed bounds.
            while ((currentBytes + itemSize > maxBytes || queue.size >= maxItems) && queue.isNotEmpty()) {
                val victimIdx = findDropIndex(allowKeyFrame = true, allowAudio = true)
                if (victimIdx < 0) break
                val removed = queue.removeAt(victimIdx)
                currentBytes -= removed.data.size.toLong()
                if (removed.isVideo) droppedVideoSamples++ else droppedAudioSamples++
                notifyOverflow = true
            }
            if (currentBytes + itemSize > maxBytes || queue.size >= maxItems) {
                if (item.isVideo) droppedVideoSamples++ else droppedAudioSamples++
                notifyOverflow = true
                return@withLock false
            }
            queue.addLast(item)
            currentBytes += itemSize
            if (currentBytes > peakBytes) peakBytes = currentBytes
            notEmpty.signal()
            true
        }
        if (notifyOverflow) maybeFireOverflow()
        return accepted
    }

    /**
     * Blocks until an item is available, or returns null once [close] is called and the queue is empty.
     */
    fun take(): Item? = lock.withLock {
        while (queue.isEmpty() && !closed) {
            try {
                notEmpty.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        if (queue.isEmpty()) return null
        val item = queue.removeFirst()
        currentBytes -= item.data.size.toLong()
        item
    }

    /** Marks the queue closed; existing items remain drainable via [take]. */
    fun close() = lock.withLock {
        closed = true
        notEmpty.signalAll()
    }

    private fun findDropIndex(allowKeyFrame: Boolean, allowAudio: Boolean): Int {
        // 1. Prefer oldest non-keyframe video sample.
        for (i in queue.indices) {
            val e = queue[i]
            if (e.isVideo && !e.isKeyFrame) return i
        }
        // 2. Next, drop oldest video keyframe when permitted.
        if (allowKeyFrame) {
            for (i in queue.indices) {
                if (queue[i].isVideo) return i
            }
        }
        // 3. Last resort to enforce hard memory cap: oldest sample (audio).
        if (allowAudio && queue.isNotEmpty()) return 0
        return -1
    }

    private fun maybeFireOverflow() {
        val cb = onOverflow ?: return
        val now = clockMs()
        val fire = lock.withLock {
            if (lastOverflowAt == Long.MIN_VALUE || now - lastOverflowAt >= overflowIntervalMs) {
                lastOverflowAt = now
                true
            } else false
        }
        if (fire) runCatching { cb.invoke() }
    }
}
