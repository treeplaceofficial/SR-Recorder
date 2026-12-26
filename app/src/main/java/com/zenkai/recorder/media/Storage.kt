package com.zenkai.recorder.media

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import kotlinx.coroutines.launch
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.rec.Reports
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One recording or screenshot in the library. */
data class Item(
    val uri: Uri,
    val name: String,
    val video: Boolean,
    val size: Long,
    val date: Long,
    val duration: Long,
    val width: Int,
    val height: Int,
    val where: Where,
) {
    enum class Where { STORE, TREE, FILE }
}

/**
 * Where files go. Videos: Movies/Zenkai, pictures: Pictures/Zenkai (MediaStore),
 * or a folder the person picked (Storage Access Framework). Android 8–9 write files directly.
 */
object Storage {
    const val FOLDER = "Zenkai"
    const val VIDEO = "video/mp4"

    /** A file being written. [commit] makes it visible, [discard] takes it away. */
    class Out internal constructor(
        private val ctx: Context,
        uri: Uri,
        val pfd: ParcelFileDescriptor,
        internal val where: Item.Where,
        file: File?,
        internal val mime: String,
        val name: String,
    ) {
        /** The chosen folder could not be written; this is the usual one. */
        var fellBack = false
            internal set
        private var done = false
        private var pfdClosed = false
        var uri: Uri = uri
            private set
        private var file: File? = file
        internal val filePath: String get() = file?.absolutePath.orEmpty()

        private fun closePfdOnce() {
            if (!pfdClosed) {
                pfdClosed = true
                runCatching { pfd.close() }
            }
        }

        /** Gives the file the name it should have (it was written under a temporary one). */
        internal fun rename(to: String) {
            runCatching {
                when (where) {
                    Item.Where.STORE -> ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, to) }, null, null)
                    Item.Where.TREE -> DocumentsContract.renameDocument(ctx.contentResolver, uri, to)?.let { Reports.move(ctx, uri, it); uri = it }
                    Item.Where.FILE -> file?.let { f ->
                        val n = File(f.parentFile, to)
                        if (f.renameTo(n)) {
                            file = n
                            val nextUri = if (done) scan(ctx, n, mime) ?: Uri.fromFile(n) else Uri.fromFile(n)
                            Reports.move(ctx, uri, nextUri)
                            uri = nextUri
                        }
                    }
                }
            }.onFailure { android.util.Log.w("Storage", "rename", it) }
        }

        fun commit(): Uri {
            if (done) return uri
            closePfdOnce()
            val published = when (where) {
                Item.Where.STORE -> {
                    if (Build.VERSION.SDK_INT >= 29) {
                        val updated = ctx.contentResolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                            null,
                            null,
                        )
                        if (updated <= 0) {
                            throw java.io.IOException("MediaStore failed to publish IS_PENDING=0 for $uri (rows=$updated)")
                        }
                    }
                    uri
                }
                Item.Where.TREE -> uri
                Item.Where.FILE -> {
                    val f = file ?: throw java.io.IOException("Missing backing file for $uri")
                    if (!f.exists() || f.length() <= 0L) {
                        throw java.io.IOException("Backing file is missing or empty after close: ${f.absolutePath}")
                    }
                    scan(ctx, f, mime)?.also { Reports.move(ctx, uri, it); uri = it } ?: uri
                }
            }
            // Mark done ONLY after publication succeeds so a failed commit() can still be discarded or abandoned for recovery.
            done = true
            return published
        }

        /** Size on disk in bytes, or 0 if unavailable. */
        fun statSize(): Long = runCatching {
            val s = if (!pfdClosed) pfd.statSize else -1L
            if (s >= 0) s else (file?.length() ?: 0L)
        }.getOrDefault(0L)

        /** True when at least one byte was written to the backing file. */
        fun hasData(): Boolean = statSize() > 0L

        /**
         * Stronger container validation than track count alone: verifies non-zero size,
         * at least one video track, and at least one readable sample.
         */
        fun playable(): Boolean = validateFd(pfd.fileDescriptor, statSize())

        /**
         * Closes the file descriptor without deleting the underlying file or its report,
         * leaving it intact on disk for crash recovery or quarantine.
         */
        fun abandonForRecovery() {
            if (done) return
            done = true
            closePfdOnce()
        }

        fun discard() {
            if (done) return
            done = true
            Reports.forget(ctx, uri)
            closePfdOnce()
            runCatching {
                when (where) {
                    Item.Where.STORE -> ctx.contentResolver.delete(uri, null, null)
                    Item.Where.TREE -> DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                    Item.Where.FILE -> file?.delete()
                }
            }
        }
    }

    fun name(p: Prefs, ext: String): String {
        val stamp = runCatching { SimpleDateFormat(p.namePattern.ifBlank { "yyyyMMdd_HHmmss" }, Locale.US).format(Date()) }
            .getOrElse { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) }
        val safe = stamp.replace(Regex("[\\\\/:*?\"<>|]"), "-")
        val pre = p.prefix.trim().replace(Regex("[\\\\/:*?\"<>|]"), "-")
        return (if (pre.isEmpty()) "" else pre + "_") + "$safe$ext"
    }

    fun treeUsable(ctx: Context, tree: String): Boolean {
        if (tree.isBlank()) return false
        val u = Uri.parse(tree)
        return ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
    }

    fun treeName(ctx: Context, tree: String): String? =
        runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.name }.getOrNull()

    fun newVideo(ctx: Context, p: Prefs): Out = newOut(ctx, p, VIDEO, ".mp4", Environment.DIRECTORY_MOVIES)

    fun newImage(ctx: Context, p: Prefs): Out {
        val (mime, ext) = when (p.shotFormat) {
            1 -> "image/jpeg" to ".jpg"
            2 -> "image/webp" to ".webp"
            else -> "image/png" to ".png"
        }
        return newOut(ctx, p, mime, ext, Environment.DIRECTORY_PICTURES)
    }

    /** A copy next to the original recording (trimming). */
    fun newCopy(ctx: Context, p: Prefs, base: String, tag: String = "cut"): Out {
        val stem = base.substringBeforeLast('.').take(80)
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
        return newOut(ctx, p, VIDEO, ".mp4", Environment.DIRECTORY_MOVIES, "${stem}_${tag}_$stamp.mp4")
    }

    /** Extracted audio track saved to Music/Zenkai (or the chosen SAF folder). */
    fun newAudio(ctx: Context, p: Prefs, base: String): Out {
        val stem = base.substringBeforeLast('.').take(80)
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
        return newOut(ctx, p, "audio/mp4", ".m4a", Environment.DIRECTORY_MUSIC, "${stem}_audio_$stamp.m4a")
    }

    /**
     * Verifies that a video file descriptor is non-empty, opens in MediaExtractor,
     * contains a video track, and yields at least one readable sample.
     */
    fun validateFd(fd: java.io.FileDescriptor, size: Long = -1L): Boolean = runCatching {
        if (size == 0L) return false
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(fd)
            val videoTrack = (0 until ex.trackCount).firstOrNull { t ->
                ex.getTrackFormat(t).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            ex.selectTrack(videoTrack)
            ex.sampleTime >= 0
        } finally { ex.release() }
    }.getOrDefault(false)

    /**
     * Turns a finished crash-safe recording into an ordinary MP4 (same picture and sound, copied).
     * Commits and validates the classic MP4 BEFORE removing the source journal so a mid-step crash
     * can never lose both copies. Returns the file to keep: the new one, or [src] itself when there
     * is nothing to do, too little room, or the copy failed.
     */
    fun classic(ctx: Context, p: Prefs, src: Out, progress: (Float) -> Unit = {}): Out {
        if (!src.mime.startsWith("video") || !Remux.fragmented(src.pfd.fileDescriptor)) return src
        val size = src.statSize()
        if (size <= 0 || free().let { it in 1 until size + 300L * 1024 * 1024 }) return src
        val stem = src.name.substringBeforeLast('.')
        val tmp = runCatching { newOut(ctx, p, VIDEO, ".mp4", Environment.DIRECTORY_MOVIES, "${stem}_zk.mp4") }.getOrNull() ?: return src
        val ok = Remux.copy(src.pfd.fileDescriptor, tmp.pfd.fileDescriptor, progress) && tmp.playable()
        if (!ok) { tmp.discard(); return src }
        // Commit the validated derivative FIRST so it is durable before we touch the original journal.
        val published = runCatching { tmp.commit() }.getOrNull()
        if (published == null) { tmp.discard(); return src }
        Reports.move(ctx, src.uri, published)
        RecoveryJournal.complete(ctx, src.uri.toString())
        src.discard()
        tmp.rename(src.name)
        return tmp
    }

    /**
     * [classic] for a recording found in the media store after a sudden stop.
     * Publishes (IS_PENDING=0) the validated copy BEFORE deleting [uri]. Returns the published URI.
     */
    private fun classicStore(ctx: Context, coll: Uri, uri: Uri): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val (name, path) = ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: return null) to (it.getString(1) ?: return null) else return null
        } ?: return null
        val src = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return null
        src.use {
            if (!Remux.fragmented(it.fileDescriptor)) return null
            if (free().let { f -> f in 1 until it.statSize + 300L * 1024 * 1024 }) return null
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name.substringBeforeLast('.') + "_zk.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, VIDEO)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val dst = ctx.contentResolver.insert(coll, values) ?: return null
            val ok = runCatching {
                ctx.contentResolver.openFileDescriptor(dst, "rw")?.use { d ->
                    Remux.copy(it.fileDescriptor, d.fileDescriptor) && validateFd(d.fileDescriptor, d.statSize)
                } ?: false
            }.getOrDefault(false)
            if (!ok) { runCatching { ctx.contentResolver.delete(dst, null, null) }; return null }
            val published = runCatching {
                ctx.contentResolver.update(dst, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0
            }.getOrDefault(false)
            if (!published) { runCatching { ctx.contentResolver.delete(dst, null, null) }; return null }
            Reports.move(ctx, uri, dst)
            runCatching { ctx.contentResolver.delete(uri, null, null) }
            runCatching { ctx.contentResolver.update(dst, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) }
            return dst
        }
    }

    /** Remuxes a recovered direct file (Android 8-9) to classic MP4 safely, keeping [srcFile] if remux fails. */
    private fun classicFile(ctx: Context, srcFile: File): File {
        val size = srcFile.length()
        if (size <= 0 || free().let { f -> f in 1 until size + 300L * 1024 * 1024 }) return srcFile
        val tmp = File(srcFile.parentFile, srcFile.nameWithoutExtension + "_zk.mp4")
        val ok = runCatching {
            ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY).use { s ->
                if (!Remux.fragmented(s.fileDescriptor)) return srcFile
                ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE).use { d ->
                    Remux.copy(s.fileDescriptor, d.fileDescriptor) && validateFd(d.fileDescriptor, tmp.length())
                }
            }
        }.getOrDefault(false)
        if (!ok) { runCatching { tmp.delete() }; return srcFile }
        Reports.move(ctx, Uri.fromFile(srcFile), Uri.fromFile(tmp))
        runCatching { srcFile.delete() }
        return if (tmp.renameTo(srcFile)) {
            Reports.move(ctx, Uri.fromFile(tmp), Uri.fromFile(srcFile))
            srcFile
        } else tmp
    }

    /** Remuxes a recovered SAF document to classic MP4 when the user's chosen tree is still writable. */
    private fun classicTree(ctx: Context, treeStr: String, uri: Uri, name: String): Uri {
        if (!treeUsable(ctx, treeStr)) return uri
        val src = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return uri
        src.use { s ->
            if (!Remux.fragmented(s.fileDescriptor)) return uri
            if (free().let { f -> f in 1 until s.statSize + 300L * 1024 * 1024 }) return uri
            val tree = runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(treeStr)) }.getOrNull() ?: return uri
            val stem = name.substringBeforeLast('.')
            val dstDoc = runCatching { tree.createFile(VIDEO, "${stem}_zk") }.getOrNull() ?: return uri
            val ok = runCatching {
                ctx.contentResolver.openFileDescriptor(dstDoc.uri, "rw")?.use { d ->
                    Remux.copy(s.fileDescriptor, d.fileDescriptor) && validateFd(d.fileDescriptor, d.statSize)
                } ?: false
            }.getOrDefault(false)
            if (!ok) { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, dstDoc.uri) }; return uri }
            Reports.move(ctx, uri, dstDoc.uri)
            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            val renamed = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, dstDoc.uri, name) }.getOrNull()
            if (renamed != null) { Reports.move(ctx, dstDoc.uri, renamed); return renamed }
            return dstDoc.uri
        }
    }

    /** Free bytes where recordings go, for the estimate of how long one can record. */
    fun free(): Long {
        val shared = runCatching { android.os.StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(0L)
        if (shared > 0) return shared
        // Shared storage lives on the data partition on every phone with Android 10+.
        return runCatching { android.os.StatFs(Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
    }

    /** Total bytes on the recording storage partition, for the free-space progress bar. */
    fun total(): Long {
        val shared = runCatching { android.os.StatFs(Environment.getExternalStorageDirectory().path).totalBytes }.getOrDefault(0L)
        if (shared > 0) return shared
        return runCatching { android.os.StatFs(Environment.getDataDirectory().path).totalBytes }.getOrDefault(0L)
    }

    internal fun newOut(ctx: Context, p: Prefs, mime: String, ext: String, dir: String, fixed: String? = null): Out {
        val name = fixed ?: name(p, ext)
        if (treeUsable(ctx, p.folder)) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(ctx, Uri.parse(p.folder))!!
                val f = tree.createFile(mime, name.substringBeforeLast('.'))!!
                val pfd = ctx.contentResolver.openFileDescriptor(f.uri, "rw")!!
                return Out(ctx, f.uri, pfd, Item.Where.TREE, null, mime, name)
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val coll = when {
                mime.startsWith("video") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                mime.startsWith("audio") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val uri = ctx.contentResolver.insert(coll, values) ?: error("MediaStore refused a new file")
            val pfd = try {
                ctx.contentResolver.openFileDescriptor(uri, "rw") ?: error("no descriptor")
            } catch (e: Exception) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                throw e
            }
            return Out(ctx, uri, pfd, Item.Where.STORE, null, mime, name).apply { fellBack = p.folder.isNotBlank() }
        }
        val folder = legacyDir(ctx, dir)
        folder.mkdirs()
        val file = File(folder, name)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        return Out(ctx, Uri.fromFile(file), pfd, Item.Where.FILE, file, mime, name).apply { fellBack = p.folder.isNotBlank() }
    }

    private fun canWriteShared(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun legacyDir(ctx: Context, dir: String): File =
        if (canWriteShared(ctx)) File(Environment.getExternalStoragePublicDirectory(dir), FOLDER)
        else File(ctx.getExternalFilesDir(dir) ?: ctx.filesDir, FOLDER)

    private fun scan(ctx: Context, f: File, mime: String): Uri? {
        val latch = CountDownLatch(1)
        var got: Uri? = null
        MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime)) { _, uri -> got = uri; latch.countDown() }
        latch.await(3, TimeUnit.SECONDS)
        return got
    }

    fun saveBitmap(ctx: Context, p: Prefs, bmp: Bitmap): Uri {
        val out = newImage(ctx, p)
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(out.pfd.fileDescriptor)).use { os ->
                val fmt = when (p.shotFormat) {
                    1 -> Bitmap.CompressFormat.JPEG
                    2 -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                    else -> Bitmap.CompressFormat.PNG
                }
                if (!bmp.compress(fmt, p.shotQuality.coerceIn(10, 100), os)) error("compress failed")
            }
            return out.commit()
        } catch (e: Exception) {
            out.discard()
            throw e
        }
    }

    /** Result of a startup crash-recovery pass. */
    data class RecoverySummary(val recovered: Int = 0, val quarantined: Int = 0)

    /** Backward-compatible entry point returning the count of recovered recordings. */
    fun dropBroken(ctx: Context, before: Long): Int = recoverAll(ctx, before).recovered

    /**
     * Recovers unfinished recordings left behind by a sudden stop across all backends:
     * MediaStore (Android 10+), SAF custom folder (TREE), and direct files (Android 8-9).
     *
     * Safety policy:
     * - Empty (0-byte) stubs are cleaned up.
     * - Playable recordings have their duration patched, are remuxed into classic MP4 when possible,
     *   and are published.
     * - Non-empty files that cannot be opened/repaired are NEVER silently deleted; they are marked
     *   [RecoveryJournal.State.QUARANTINED] so user data is preserved.
     */
    fun recoverAll(ctx: Context, before: Long): RecoverySummary {
        if (com.zenkai.recorder.rec.Rec.state.value.busy) return RecoverySummary()
        com.zenkai.recorder.rec.Rec.set(ctx) {
            if (it.phase == com.zenkai.recorder.rec.Phase.IDLE) it.copy(phase = com.zenkai.recorder.rec.Phase.RECOVERING) else it
        }
        var saved = 0
        var quarantined = 0
        val handled = HashSet<String>()
        val alreadyQuarantined = RecoveryJournal.quarantined(ctx).mapTo(HashSet()) { it.uri }
        try {
            val prefs = runCatching { (ctx.applicationContext as com.zenkai.recorder.App).settings.now() }.getOrNull()
            // 1. Journaled sessions (works on MediaStore, SAF, and Android 8-9 direct files).
            for (entry in RecoveryJournal.pendingBefore(ctx, before)) {
                handled += entry.uri
                when (entry.where) {
                    Item.Where.STORE -> {
                        val r = recoverStoreUri(ctx, Uri.parse(entry.uri), entry.name)
                        when (r) {
                            RecoverOutcome.RECOVERED -> { saved++; RecoveryJournal.complete(ctx, entry.uri) }
                            RecoverOutcome.EMPTY_REMOVED, RecoverOutcome.MISSING -> RecoveryJournal.complete(ctx, entry.uri)
                            RecoverOutcome.QUARANTINED -> { quarantined++; RecoveryJournal.markState(ctx, entry.uri, RecoveryJournal.State.QUARANTINED) }
                        }
                    }
                    Item.Where.TREE -> {
                        val r = recoverTreeUri(ctx, prefs?.folder.orEmpty(), Uri.parse(entry.uri), entry.name)
                        when (r) {
                            RecoverOutcome.RECOVERED -> { saved++; RecoveryJournal.complete(ctx, entry.uri) }
                            RecoverOutcome.EMPTY_REMOVED, RecoverOutcome.MISSING -> RecoveryJournal.complete(ctx, entry.uri)
                            RecoverOutcome.QUARANTINED -> { quarantined++; RecoveryJournal.markState(ctx, entry.uri, RecoveryJournal.State.QUARANTINED) }
                        }
                    }
                    Item.Where.FILE -> {
                        val r = recoverDirectFile(ctx, entry.filePath, entry.name)
                        when (r) {
                            RecoverOutcome.RECOVERED -> { saved++; RecoveryJournal.complete(ctx, entry.uri) }
                            RecoverOutcome.EMPTY_REMOVED, RecoverOutcome.MISSING -> RecoveryJournal.complete(ctx, entry.uri)
                            RecoverOutcome.QUARANTINED -> { quarantined++; RecoveryJournal.markState(ctx, entry.uri, RecoveryJournal.State.QUARANTINED) }
                        }
                    }
                }
            }

            // 2. Orphaned MediaStore IS_PENDING=1 rows not present in the journal (Android 10+).
            if (Build.VERSION.SDK_INT >= 29) {
                for (coll in listOf(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))) {
                    val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DISPLAY_NAME)
                    val sel = "${MediaStore.MediaColumns.IS_PENDING}=1 AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                    val args = arrayOf("%/$FOLDER/%")
                    val c = if (Build.VERSION.SDK_INT >= 30) {
                        ctx.contentResolver.query(coll, proj, Bundle().apply {
                            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
                            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                        }, null)
                    } else {
                        @Suppress("DEPRECATION")
                        ctx.contentResolver.query(MediaStore.setIncludePending(coll), proj, sel, args, null)
                    }
                    c?.use {
                        while (it.moveToNext()) {
                            if (it.getLong(1) >= before) continue
                            val dname = it.getString(2).orEmpty()
                            val uri = ContentUris.withAppendedId(coll, it.getLong(0))
                            val uriStr = uri.toString()
                            if (uriStr in handled || uriStr in alreadyQuarantined) continue
                            if (!coll.toString().contains("video")) {
                                // Pending image stub: delete 0-byte stubs, validate and publish readable screenshots.
                                val imgCheck = runCatching {
                                    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                                        val sz = fd.statSize
                                        if (sz <= 0L) return@use 0
                                        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        android.graphics.BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, opts)
                                        if (opts.outWidth > 0 && opts.outHeight > 0) 1 else -1
                                    } ?: 0
                                }.getOrDefault(-1)
                                when (imgCheck) {
                                    0 -> runCatching { ctx.contentResolver.delete(uri, null, null) }
                                    1 -> runCatching {
                                        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                                    }
                                    // -1: non-empty but unreadable -> leave intact (never silently delete non-empty user data).
                                }
                                continue
                            }
                            when (recoverStoreUri(ctx, uri, dname)) {
                                RecoverOutcome.RECOVERED -> saved++
                                RecoverOutcome.QUARANTINED -> {
                                    quarantined++
                                    RecoveryJournal.track(ctx, RecoveryJournal.Entry(
                                        sessionId = "orphan",
                                        uri = uriStr,
                                        name = dname,
                                        where = Item.Where.STORE,
                                        startedAtSec = it.getLong(1),
                                        state = RecoveryJournal.State.QUARANTINED,
                                    ))
                                }
                                RecoverOutcome.EMPTY_REMOVED, RecoverOutcome.MISSING -> {}
                            }
                        }
                    }
                }
            }
        } finally {
            com.zenkai.recorder.rec.Rec.set(ctx) {
                if (it.phase == com.zenkai.recorder.rec.Phase.RECOVERING) it.copy(phase = com.zenkai.recorder.rec.Phase.IDLE) else it
            }
        }
        return RecoverySummary(saved, quarantined)
    }

    private enum class RecoverOutcome { RECOVERED, EMPTY_REMOVED, MISSING, QUARANTINED }

    private fun noteRecovered(ctx: Context, dname: String) {
        val name = dname.removeSuffix("_zk.mp4").let { n -> if (n.endsWith(".mp4")) n else "$n.mp4" }
        val app = ctx.applicationContext as? com.zenkai.recorder.App ?: return
        app.scope.launch { app.settings.update { p -> p.copy(recovered = p.recovered + name) } }
    }

    private fun recoverStoreUri(ctx: Context, uri: Uri, dname: String): RecoverOutcome {
        if (Build.VERSION.SDK_INT < 29) return RecoverOutcome.MISSING
        val pfd = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return RecoverOutcome.MISSING
        val (size, plays) = pfd.use { fd ->
            val sz = runCatching { fd.statSize }.getOrDefault(0L)
            sz to (sz > 0L && validateFd(fd.fileDescriptor, sz))
        }
        if (size <= 0L) {
            runCatching { ctx.contentResolver.delete(uri, null, null) }
            return RecoverOutcome.EMPTY_REMOVED
        }
        if (!plays) return RecoverOutcome.QUARANTINED
        runCatching {
            ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                if (Remux.fragmented(fd.fileDescriptor)) {
                    com.zenkai.recorder.rec.engine.Mp4Duration.patch(fd.fileDescriptor, com.zenkai.recorder.rec.engine.Mp4Duration.measure(fd.fileDescriptor) + 33_000)
                }
            }
        }
        val coll = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val remuxed = runCatching { classicStore(ctx, coll, uri) }.getOrNull()
        if (remuxed != null) {
            noteRecovered(ctx, dname)
            return RecoverOutcome.RECOVERED
        }
        val published = runCatching {
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0
        }.getOrDefault(false)
        if (published) {
            noteRecovered(ctx, dname)
            return RecoverOutcome.RECOVERED
        }
        return RecoverOutcome.QUARANTINED
    }

    private fun recoverTreeUri(ctx: Context, treeStr: String, uri: Uri, dname: String): RecoverOutcome {
        val pfd = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return RecoverOutcome.MISSING
        val (size, plays) = pfd.use { fd ->
            val sz = runCatching { fd.statSize }.getOrDefault(0L)
            sz to (sz > 0L && validateFd(fd.fileDescriptor, sz))
        }
        if (size <= 0L) {
            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            return RecoverOutcome.EMPTY_REMOVED
        }
        if (!plays) return RecoverOutcome.QUARANTINED
        runCatching {
            ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                if (Remux.fragmented(fd.fileDescriptor)) {
                    com.zenkai.recorder.rec.engine.Mp4Duration.patch(fd.fileDescriptor, com.zenkai.recorder.rec.engine.Mp4Duration.measure(fd.fileDescriptor) + 33_000)
                }
            }
        }
        runCatching { classicTree(ctx, treeStr, uri, dname) }
        noteRecovered(ctx, dname)
        return RecoverOutcome.RECOVERED
    }

    private fun recoverDirectFile(ctx: Context, filePath: String, dname: String): RecoverOutcome {
        if (filePath.isBlank()) return RecoverOutcome.MISSING
        val f = File(filePath)
        if (!f.exists()) return RecoverOutcome.MISSING
        val size = f.length()
        if (size <= 0L) {
            runCatching { f.delete() }
            return RecoverOutcome.EMPTY_REMOVED
        }
        val plays = runCatching {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                validateFd(fd.fileDescriptor, size)
            }
        }.getOrDefault(false)
        if (!plays) return RecoverOutcome.QUARANTINED
        runCatching {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE).use { fd ->
                if (Remux.fragmented(fd.fileDescriptor)) {
                    com.zenkai.recorder.rec.engine.Mp4Duration.patch(fd.fileDescriptor, com.zenkai.recorder.rec.engine.Mp4Duration.measure(fd.fileDescriptor) + 33_000)
                }
            }
        }
        val finalFile = runCatching { classicFile(ctx, f) }.getOrDefault(f)
        scan(ctx, finalFile, VIDEO)?.let { Reports.move(ctx, Uri.fromFile(finalFile), it) }
        noteRecovered(ctx, dname.ifBlank { finalFile.name })
        return RecoverOutcome.RECOVERED
    }

    // ---------- library ----------

    /** Throws when the media store cannot answer (for example while the phone is still starting). */
    fun list(ctx: Context, p: Prefs, video: Boolean): List<Item> {
        val out = ArrayList<Item>()
        out += listStore(ctx, video)
        if (treeUsable(ctx, p.folder)) runCatching { out += listTree(ctx, p.folder, video) }
        if (Build.VERSION.SDK_INT < 29) runCatching { out += listPrivate(ctx, video) }
        return out.distinctBy { it.uri }.sortedByDescending { it.date }
    }

    private fun listStore(ctx: Context, video: Boolean): List<Item> {
        val coll = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val proj = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
        )
        if (video) proj += MediaStore.Video.VideoColumns.DURATION
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29) {
            val col = MediaStore.MediaColumns.RELATIVE_PATH
            "$col LIKE ?" to arrayOf("%/$FOLDER/%")
        } else {
            @Suppress("DEPRECATION")
            val col = MediaStore.MediaColumns.DATA
            "$col LIKE ?" to arrayOf("%/$FOLDER/%")
        }
        val list = ArrayList<Item>()
        val cursor = ctx.contentResolver.query(coll, proj.toTypedArray(), sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            ?: throw IllegalStateException("media store did not answer")
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                list += Item(
                    uri = ContentUris.withAppendedId(coll, id),
                    name = c.getString(1) ?: "",
                    video = video,
                    size = c.getLong(2),
                    date = c.getLong(3) * 1000,
                    duration = if (video) c.getLong(6) else 0,
                    width = c.getInt(4),
                    height = c.getInt(5),
                    where = Item.Where.STORE,
                )
            }
        }
        return list
    }

    private fun listTree(ctx: Context, tree: String, video: Boolean): List<Item> {
        val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(tree)) ?: return emptyList()
        return dir.listFiles().filter { f -> f.isFile && (f.type ?: "").startsWith(if (video) "video/" else "image/") }.take(300).map { f ->
            Item(f.uri, f.name ?: "", video, f.length(), f.lastModified(), if (video) duration(ctx, f.uri) else 0, 0, 0, Item.Where.TREE)
        }
    }

    private fun listPrivate(ctx: Context, video: Boolean): List<Item> {
        val dir = File(ctx.getExternalFilesDir(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) ?: return emptyList(), FOLDER)
        return (dir.listFiles() ?: return emptyList()).filter { it.isFile }.map { f ->
            val u = Uri.fromFile(f)
            Item(u, f.name, video, f.length(), f.lastModified(), if (video) duration(ctx, u) else 0, 0, 0, Item.Where.FILE)
        }
    }

    fun duration(ctx: Context, uri: Uri): Long = runCatching {
        MediaMetadataRetriever().run {
            try {
                setDataSource(ctx, uri)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally { release() }
        }
    }.getOrDefault(0L)

    /** Deletes, or gives the system's question to ask the person (files Android does not count as ours). */
    fun delete(ctx: Context, items: List<Item>): IntentSender? {
        val asks = ArrayList<Uri>()
        for (it in items) {
            try {
                when (it.where) {
                    Item.Where.STORE -> ctx.contentResolver.delete(it.uri, null, null)
                    Item.Where.TREE -> DocumentsContract.deleteDocument(ctx.contentResolver, it.uri)
                    Item.Where.FILE -> it.uri.path?.let { p -> File(p).delete() }
                }
                Reports.forget(ctx, it.uri)
                Reports.forgetOld(ctx, it.name)
                com.zenkai.recorder.core.Marks.drop(ctx, it.name)
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 30) asks += it.uri
                else if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) return e.userAction.actionIntent.intentSender
                else throw e
            }
        }
        if (asks.isNotEmpty() && Build.VERSION.SDK_INT >= 30) return MediaStore.createDeleteRequest(ctx.contentResolver, asks).intentSender
        return null
    }

    fun rename(ctx: Context, item: Item, newName: String): Boolean {
        val ext = item.name.substringAfterLast('.', "")
        val clean = newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "-").let { if (ext.isNotEmpty() && !it.endsWith(".$ext")) "$it.$ext" else it }
        if (clean.isBlank()) return false
        val ok = runCatching {
            when (item.where) {
                Item.Where.STORE -> ctx.contentResolver.update(item.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, clean) }, null, null) > 0
                Item.Where.TREE -> DocumentsContract.renameDocument(ctx.contentResolver, item.uri, clean)?.also { Reports.move(ctx, item.uri, it) } != null
                Item.Where.FILE -> item.uri.path?.let { p -> File(File(p).parentFile, clean).let { n -> File(p).renameTo(n).also { ok -> if (ok) Reports.move(ctx, item.uri, Uri.fromFile(n)) } } } ?: false
            }
        }.getOrDefault(false)
        // What is kept by the name (marks, favourite, recovered) follows the file.
        if (ok && clean != item.name) {
            com.zenkai.recorder.core.Marks.rename(ctx, item.name, clean)
            Reports.renamed(ctx, item.name, clean)
            val app = ctx.applicationContext as com.zenkai.recorder.App
            app.scope.launch {
                app.settings.update { p ->
                    p.copy(
                        favs = if (item.name in p.favs) p.favs - item.name + clean else p.favs,
                        recovered = if (item.name in p.recovered) p.recovered - item.name + clean else p.recovered,
                    )
                }
            }
        }
        return ok
    }

    /** A content:// address other apps can open. */
    fun shareable(ctx: Context, item: Item): Uri =
        if (item.where == Item.Where.FILE) androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", File(item.uri.path!!)) else item.uri
}
