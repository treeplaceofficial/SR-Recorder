package com.srrecorder.app.media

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
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.rec.Reports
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
 * Where files go. Videos: Movies/SR Recorder, pictures: Pictures/SR Recorder (MediaStore),
 * or a folder the person picked (Storage Access Framework). Android 8–9 write files directly.
 */
object Storage {
    const val FOLDER = "SR Recorder"
    /** The folder of the app's earlier name: its recordings are still listed. */
    const val OLD_FOLDER = "Recora"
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
        var uri: Uri = uri
            private set
        private var file: File? = file

        /** Gives the file the name it should have (it was written under a temporary one). */
        internal fun rename(to: String) {
            runCatching {
                when (where) {
                    Item.Where.STORE -> ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, to) }, null, null)
                    Item.Where.TREE -> DocumentsContract.renameDocument(ctx.contentResolver, uri, to)?.let { Reports.move(ctx, uri, it); uri = it }
                    Item.Where.FILE -> file?.let { f -> val n = File(f.parentFile, to); if (f.renameTo(n)) { file = n; Reports.move(ctx, uri, Uri.fromFile(n)); uri = Uri.fromFile(n) } }
                }
            }.onFailure { android.util.Log.w("Storage", "rename", it) }
        }

        fun commit(): Uri {
            if (done) return uri
            done = true
            runCatching { pfd.close() }
            return when (where) {
                Item.Where.STORE -> {
                    if (Build.VERSION.SDK_INT >= 29) {
                        runCatching { ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
                    }
                    uri
                }
                Item.Where.TREE -> uri
                Item.Where.FILE -> scan(ctx, file!!, mime)?.also { Reports.move(ctx, uri, it) } ?: uri
            }
        }

        /** The file opens as a video with at least one track: a recorder that died mid-way leaves no index. */
        fun playable(): Boolean = runCatching {
            val ex = android.media.MediaExtractor()
            try {
                ex.setDataSource(pfd.fileDescriptor)
                ex.trackCount > 0
            } finally { ex.release() }
        }.getOrDefault(false)

        fun discard() {
            if (done) return
            done = true
            Reports.forget(ctx, uri)
            runCatching { pfd.close() }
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

    /**
     * Turns a finished crash-safe recording into an ordinary MP4 (same picture and sound, copied).
     * Returns the file to keep: the new one, or [src] itself when there is nothing to do, too little
     * room, or the copy failed (the crash-safe file plays too).
     */
    fun classic(ctx: Context, p: Prefs, src: Out, progress: (Float) -> Unit = {}): Out {
        if (!src.mime.startsWith("video") || !Remux.fragmented(src.pfd.fileDescriptor)) return src
        val size = runCatching { src.pfd.statSize }.getOrDefault(0L)
        if (size <= 0 || free().let { it in 1 until size + 300L * 1024 * 1024 }) return src
        val stem = src.name.substringBeforeLast('.')
        val tmp = runCatching { newOut(ctx, p, VIDEO, ".mp4", Environment.DIRECTORY_MOVIES, "${stem}_sr.mp4") }.getOrNull() ?: return src
        val ok = Remux.copy(src.pfd.fileDescriptor, tmp.pfd.fileDescriptor, progress) && tmp.playable()
        if (!ok) { tmp.discard(); return src }
        Reports.move(ctx, src.uri, tmp.uri)
        src.discard()
        tmp.rename(src.name)
        return tmp
    }

    /** [classic] for a recording found in the media store after a sudden stop. Returns the new item, still pending. */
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
                put(MediaStore.MediaColumns.DISPLAY_NAME, name.substringBeforeLast('.') + "_sr.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, VIDEO)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val dst = ctx.contentResolver.insert(coll, values) ?: return null
            val ok = runCatching { ctx.contentResolver.openFileDescriptor(dst, "rw")?.use { d -> Remux.copy(it.fileDescriptor, d.fileDescriptor) } ?: false }.getOrDefault(false)
            if (!ok) { runCatching { ctx.contentResolver.delete(dst, null, null) }; return null }
            Reports.move(ctx, uri, dst)
            runCatching { ctx.contentResolver.delete(uri, null, null) }
            runCatching { ctx.contentResolver.update(dst, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) }
            return dst
        }
    }

    /** Free bytes where recordings go, for the estimate of how long one can record. */
    fun free(): Long {
        val shared = runCatching { android.os.StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(0L)
        if (shared > 0) return shared
        // Shared storage lives on the data partition on every phone with Android 10+.
        return runCatching { android.os.StatFs(Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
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
            val coll = if (mime.startsWith("video")) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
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

    /** Recordings left half-written when the process was killed (Android 10+: still pending). */
    /**
     * Files left unfinished by a sudden stop. A recording that still plays (fragmented MP4 keeps it readable)
     * is kept and shown; the rest is removed. Returns how many recordings came back.
     */
    fun dropBroken(ctx: Context, before: Long): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        if (com.srrecorder.app.rec.Rec.state.value.busy) return 0
        var saved = 0
        // Anything begun before this process ([before], seconds) belongs to one that is gone.
        val cut = before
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
                    if (it.getLong(1) >= cut) continue
                    val dname = it.getString(2).orEmpty()
                    val uri = ContentUris.withAppendedId(coll, it.getLong(0))
                    val plays = coll.toString().contains("video") && runCatching {
                        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                            val ex = android.media.MediaExtractor()
                            try {
                                ex.setDataSource(fd.fileDescriptor)
                                (0 until ex.trackCount).any { t -> ex.getTrackFormat(t).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } &&
                                    run { ex.selectTrack(0); ex.sampleTime >= 0 }
                            } finally { ex.release() }
                        } ?: false
                    }.getOrDefault(false)
                    if (plays) {
                        // Its length is not in its header yet: count it from the samples and write it in.
                        // (An ordinary MP4 left unpublished by a crash right after its copy already has it.)
                        runCatching { ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                            if (Remux.fragmented(fd.fileDescriptor))
                                com.srrecorder.app.rec.engine.Mp4Duration.patch(fd.fileDescriptor, com.srrecorder.app.rec.engine.Mp4Duration.measure(fd.fileDescriptor) + 33_000)
                        } }
                        // Then into an ordinary MP4, as a recording that ended well would be.
                        val keep = runCatching { classicStore(ctx, coll, uri) }.getOrNull() ?: uri
                        runCatching { ctx.contentResolver.update(keep, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
                            .onSuccess {
                                saved++
                                // Shown in the list as «восстановлено», so the person knows this one was saved after a crash.
                                val name = dname.removeSuffix("_sr.mp4").let { n -> if (n.endsWith(".mp4")) n else "$n.mp4" }
                                val app = ctx.applicationContext as com.srrecorder.app.App
                                app.scope.launch { app.settings.update { p -> p.copy(recovered = p.recovered + name) } }
                            }
                    } else runCatching { ctx.contentResolver.delete(uri, null, null) }
                }
            }
        }
        return saved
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
        // Recordings made under the app's earlier name are shown too.
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%/$FOLDER/%", "%/$OLD_FOLDER/%")
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.MediaColumns.DATA} LIKE ? OR ${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/$FOLDER/%", "%/$OLD_FOLDER/%")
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
                com.srrecorder.app.core.Marks.drop(ctx, it.name)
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
            com.srrecorder.app.core.Marks.rename(ctx, item.name, clean)
            Reports.renamed(ctx, item.name, clean)
            val app = ctx.applicationContext as com.srrecorder.app.App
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
