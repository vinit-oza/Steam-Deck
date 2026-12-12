package com.deskdeck.app.files

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.deskdeck.app.net.IncomingFile
import com.deskdeck.app.net.IncomingFiles
import com.deskdeck.app.net.OutgoingFile
import com.deskdeck.app.net.SavedFile
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Names from the PC or another app, made safe to use as one file name. */
fun cleanFileName(raw: String): String {
    val base = raw.replace('\\', '/').substringAfterLast('/')
        .map { if (it.code < 32 || it in "<>:\"|?*") '_' else it }.joinToString("")
        .trim().trimStart('.').trimEnd('.', ' ')
    val name = base.ifEmpty { "file" }
    return if (name.length <= 150) name else name.take(120) + "." + name.substringAfterLast('.', "").take(20)
}

fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** A file picked with the system file picker (or shared from another app), streamed straight from its provider. */
class UriFile private constructor(private val context: Context, private val uri: Uri, override val name: String, override val size: Long) : OutgoingFile {
    override fun open(): InputStream = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't read $name")

    companion object {
        /** Reads name and size. Returns null for files the phone won't let DeskDeck read. */
        fun of(context: Context, uri: Uri): UriFile? = try {
            var name: String? = null
            var size = -1L
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
            if (size < 0) size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            if (size < 0) {
                // Some providers don't know the size up front: count it once.
                size = context.contentResolver.openInputStream(uri)?.use { s -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val r = s.read(b); if (r < 0) break; n += r }; n } ?: -1L
            }
            if (size < 0) null else UriFile(context, uri, cleanFileName(name ?: uri.lastPathSegment ?: "file"), size)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Saves files from the PC in Downloads/DeskDeck (Android 10+, through MediaStore, no permission needed).
 * On Android 8 and 9 they go to DeskDeck's own Download folder (Android/data/com.deskdeck.app/files/Download),
 * which needs no storage permission either.
 */
class DownloadsFiles(private val context: Context) : IncomingFiles {
    override fun begin(name: String, size: Long): IncomingFile {
        val clean = cleanFileName(name)
        return if (Build.VERSION.SDK_INT >= 29) mediaStore(clean) else legacy(clean)
    }

    @androidx.annotation.RequiresApi(29)
    private fun mediaStore(name: String): IncomingFile {
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DeskDeck")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Couldn't create $name in Downloads")
        // A seekable file, so parallel connections can each write their part where it belongs.
        val os = try {
            ParcelFileDescriptor.AutoCloseOutputStream(cr.openFileDescriptor(uri, "rw") ?: throw IOException("Couldn't write $name"))
        } catch (e: Exception) { cr.delete(uri, null, null); throw e }
        val ch = os.channel
        return object : IncomingFile {
            override fun write(offset: Long, data: ByteArray, off: Int, len: Int) = writeAt(ch, offset, data, off, len)
            override fun commit(): SavedFile {
                os.close()
                cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                val shown = cr.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: name
                return SavedFile(shown, uri.toString())
            }
            override fun abort() { runCatching { os.close() }; runCatching { cr.delete(uri, null, null) } }
        }
    }

    private fun legacy(name: String): IncomingFile {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "Download"), "DeskDeck").apply { mkdirs() }
        var f = File(dir, name)
        var i = 2
        while (f.exists()) { f = File(dir, "${name.substringBeforeLast('.')} ($i)${name.substringAfterLast('.', "").let { if (it.isEmpty() || !name.contains('.')) "" else ".$it" }}"); i++ }
        val target = f
        val part = File(dir, ".${target.name}.part")
        val raf = RandomAccessFile(part, "rw")
        val ch = raf.channel
        return object : IncomingFile {
            override fun write(offset: Long, data: ByteArray, off: Int, len: Int) = writeAt(ch, offset, data, off, len)
            override fun commit(): SavedFile {
                raf.close()
                if (!part.renameTo(target)) throw IOException("Couldn't save ${target.name}")
                return SavedFile(target.name, FileProvider.getUriForFile(context, context.packageName + ".files", target).toString())
            }
            override fun abort() { runCatching { raf.close() }; part.delete() }
        }
    }
}

private fun writeAt(ch: FileChannel, offset: Long, data: ByteArray, off: Int, len: Int) {
    val bb = ByteBuffer.wrap(data, off, len)
    var p = offset
    while (bb.hasRemaining()) p += ch.write(bb, p)
}

/** Opens a received file in whatever app handles it. Returns an error message, or null. */
fun openSavedFile(context: Context, file: SavedFile): String? = try {
    val uri = Uri.parse(file.ref)
    context.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(file.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    null
} catch (e: ActivityNotFoundException) {
    "No app on this phone can open ${file.name}."
} catch (e: Exception) {
    "Couldn't open ${file.name}."
}
