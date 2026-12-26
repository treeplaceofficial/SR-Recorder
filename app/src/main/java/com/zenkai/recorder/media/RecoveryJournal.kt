package com.zenkai.recorder.media

import android.content.Context
import java.io.File

/**
 * Durable journal of recordings currently being written or finalized across all storage backends
 * (MediaStore, SAF tree, and Android 8-9 direct files).
 *
 * Uses a plain percent-escaped line format with atomic temp-file replacement so it has no
 * Android/JSON runtime dependencies and is directly testable on the JVM.
 */
object RecoveryJournal {
    enum class State { RECORDING, FINALIZING, QUARANTINED }

    data class Entry(
        val sessionId: String,
        val uri: String,
        val name: String,
        val where: Item.Where,
        val filePath: String = "",
        val startedAtSec: Long,
        val state: State = State.RECORDING,
        val partIndex: Int = 1,
    )

    private const val FILE_NAME = "recovery_journal.txt"
    private const val HEADER = "#ZENKAI_JOURNAL_V1"

    private fun store(ctx: Context) = Store(File(ctx.filesDir, FILE_NAME))

    @Synchronized
    fun track(ctx: Context, entry: Entry) = store(ctx).upsert(entry)

    @Synchronized
    fun markState(ctx: Context, uri: String, state: State): Boolean = store(ctx).markState(uri, state)

    @Synchronized
    fun complete(ctx: Context, uri: String): Boolean = store(ctx).remove(uri)

    @Synchronized
    fun pendingBefore(ctx: Context, beforeSec: Long): List<Entry> = store(ctx).pendingBefore(beforeSec)

    @Synchronized
    fun quarantined(ctx: Context): List<Entry> = store(ctx).list().filter { it.state == State.QUARANTINED }

    @Synchronized
    fun all(ctx: Context): List<Entry> = store(ctx).list()

    /**
     * File-backed journal store. Separated from [Context] for deterministic unit testing.
     */
    internal class Store(private val file: File) {
        private val backupFile: File get() = File(file.parentFile, "${file.name}.bak")

        fun list(): List<Entry> {
            val primary = readValid(file)
            if (primary != null) return primary
            return readValid(backupFile) ?: emptyList()
        }

        private fun readValid(target: File): List<Entry>? {
            if (!target.exists() || target.length() == 0L) return null
            val text = runCatching { target.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            val hasHeader = text.lineSequence().firstOrNull()?.trim() == HEADER
            val parsed = parse(text)
            // A journal with the valid V1 header and 0 entries is legitimately empty (do NOT fall back to .bak).
            if (hasHeader) return parsed
            // Legacy/headerless file: treat non-blank text yielding 0 entries as corrupt so .bak can recover.
            if (parsed.isEmpty() && text.isNotBlank()) return null
            return parsed
        }

        fun upsert(entry: Entry) {
            val entries = list().filterNot { it.uri == entry.uri }.toMutableList()
            entries.add(entry)
            save(entries)
        }

        fun markState(uri: String, state: State): Boolean {
            val entries = list()
            var changed = false
            val updated = entries.map {
                if (it.uri == uri) {
                    changed = true
                    it.copy(state = state)
                } else it
            }
            if (changed) save(updated)
            return changed
        }

        fun remove(uri: String): Boolean {
            val entries = list()
            val remaining = entries.filterNot { it.uri == uri }
            if (remaining.size == entries.size) return false
            save(remaining)
            return true
        }

        /** Entries from earlier processes (started strictly before [beforeSec]) that still need recovery. */
        fun pendingBefore(beforeSec: Long): List<Entry> =
            list().filter { it.startedAtSec < beforeSec && it.state != State.QUARANTINED }

        private fun writeSynced(target: File, bytes: ByteArray) {
            java.io.FileOutputStream(target).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }

        private fun save(entries: List<Entry>) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            val bodyBytes = format(entries).toByteArray(Charsets.UTF_8)
            // 1. Preserve last known-good non-empty journal in .bak before touching primary file.
            if (entries.isNotEmpty() && file.exists() && file.length() > 0L) {
                runCatching { writeSynced(backupFile, file.readBytes()) }
            }
            // 2. Write and fsync temp file (always non-empty due to HEADER).
            writeSynced(tmp, bodyBytes)
            // 3. Prefer atomic move; fall back safely while backup stays intact.
            val moved = runCatching {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
                true
            }.getOrElse {
                tmp.renameTo(file) || runCatching {
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                    true
                }.getOrDefault(false)
            }
            if (!moved) {
                writeSynced(file, bodyBytes)
                runCatching { tmp.delete() }
            }
            // 4. When journal is genuinely empty, remove stale .bak so completed entries can never resurrect.
            if (entries.isEmpty() && backupFile.exists()) {
                runCatching { backupFile.delete() }
            }
        }
    }

    internal fun format(entries: List<Entry>): String = buildString {
        append(HEADER).append('\n')
        for (e in entries) {
            append(esc(e.sessionId)).append('|')
            append(esc(e.uri)).append('|')
            append(esc(e.name)).append('|')
            append(e.where.name).append('|')
            append(esc(e.filePath)).append('|')
            append(e.startedAtSec).append('|')
            append(e.state.name).append('|')
            append(e.partIndex).append('\n')
        }
    }

    internal fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (raw in text.lineSequence()) {
            if (raw.isBlank() || raw.startsWith('#')) continue
            val parts = raw.split('|')
            if (parts.size < 8) continue
            val where = runCatching { Item.Where.valueOf(parts[3]) }.getOrNull() ?: continue
            val started = parts[5].toLongOrNull() ?: continue
            val state = runCatching { State.valueOf(parts[6]) }.getOrNull() ?: continue
            val partIdx = parts[7].toIntOrNull() ?: continue
            val uri = unesc(parts[1])
            if (uri.isEmpty()) continue
            out += Entry(
                sessionId = unesc(parts[0]),
                uri = uri,
                name = unesc(parts[2]),
                where = where,
                filePath = unesc(parts[4]),
                startedAtSec = started,
                state = state,
                partIndex = partIdx,
            )
        }
        return out
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '%' -> append("%25")
                '|' -> append("%7C")
                '\n' -> append("%0A")
                '\r' -> append("%0D")
                else -> append(c)
            }
        }
    }

    private fun unesc(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 3
                    continue
                }
            }
            out.append(s[i])
            i++
        }
        return out.toString()
    }
}
