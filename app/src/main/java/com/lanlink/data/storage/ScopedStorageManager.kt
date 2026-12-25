package com.lanlink.data.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.lanlink.domain.security.LanCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile

data class ResolvedSourceFile(
    val uriString: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256Hex: String
)

/**
 * Android 14+ Scoped Storage manager for LanLink.
 * - Reads user-picked documents/images/videos via ContentResolver (no legacy storage permissions).
 * - Maintains resumable partial files in app-private storage during transfers.
 * - Commits verified incoming files to MediaStore (Downloads/LanLink or Movies/Pictures) or
 *   app-private media folders for voice/video notes.
 */
interface LanFileStorage {
    fun getPartialTransferFile(transferId: String): File
    fun getVoiceNoteOutputFile(messageId: String): File
    fun getVideoNoteOutputFile(messageId: String): File
    fun getReceivedMediaFile(transferId: String, fileName: String): File
    suspend fun inspectFile(uriOrPath: String): ResolvedSourceFile
    fun openInputStream(uriOrPath: String, offsetBytes: Long = 0L): InputStream
    suspend fun computeSha256(file: File): String
    suspend fun finalizeReceivedFile(
        partialFile: File,
        transferId: String,
        fileName: String,
        mimeType: String,
        exportToDownloads: Boolean
    ): String
    fun deleteFileQuietly(pathOrUri: String?)
}

class ScopedStorageManager(private val context: Context) : LanFileStorage {

    private val partialDir: File
        get() = File(context.filesDir, "transfers/partial").apply { mkdirs() }

    private val receivedDir: File
        get() = File(context.filesDir, "transfers/received").apply { mkdirs() }

    private val voiceNotesDir: File
        get() = File(context.filesDir, "media/voice_notes").apply { mkdirs() }

    private val videoNotesDir: File
        get() = File(context.filesDir, "media/video_notes").apply { mkdirs() }

    override fun getPartialTransferFile(transferId: String): File {
        val safeId = sanitizeFilename(transferId)
        return File(partialDir, "$safeId.part")
    }

    override fun getVoiceNoteOutputFile(messageId: String): File {
        return File(voiceNotesDir, "vn_${sanitizeFilename(messageId)}.m4a")
    }

    override fun getVideoNoteOutputFile(messageId: String): File {
        return File(videoNotesDir, "cvn_${sanitizeFilename(messageId)}.mp4")
    }

    override fun getReceivedMediaFile(transferId: String, fileName: String): File {
        return File(receivedDir, "${sanitizeFilename(transferId)}_${sanitizeFilename(fileName)}")
    }

    override suspend fun inspectFile(uriOrPath: String): ResolvedSourceFile = withContext(Dispatchers.IO) {
        val directFile = File(uriOrPath)
        if (directFile.exists() && directFile.isFile) {
            val hash = FileInputStream(directFile).use { LanCrypto.sha256Hex(it) }
            val mime = guessMimeType(directFile.name)
            return@withContext ResolvedSourceFile(
                uriString = directFile.absolutePath,
                fileName = directFile.name,
                mimeType = mime,
                sizeBytes = directFile.length(),
                sha256Hex = hash
            )
        }

        val uri = Uri.parse(uriOrPath)
        var displayName = "lanlink_file"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: guessMimeType(displayName)
        var measuredBytes = 0L
        val hash = context.contentResolver.openInputStream(uri)?.use { input ->
            val counting = object : InputStream() {
                override fun read(): Int = input.read().also { if (it != -1) measuredBytes++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = input.read(b, off, len)
                    if (n > 0) measuredBytes += n
                    return n
                }
            }
            LanCrypto.sha256Hex(counting)
        } ?: throw IllegalStateException("Cannot open content URI: $uriOrPath")

        ResolvedSourceFile(
            uriString = uriOrPath,
            fileName = sanitizeFilename(displayName),
            mimeType = mime,
            sizeBytes = if (size > 0L) size else measuredBytes,
            sha256Hex = hash
        )
    }

    override fun openInputStream(uriOrPath: String, offsetBytes: Long): InputStream {
        val directFile = File(uriOrPath)
        if (directFile.exists() && directFile.isFile) {
            val raf = RandomAccessFile(directFile, "r")
            if (offsetBytes > 0L) raf.seek(offsetBytes)
            return object : InputStream() {
                override fun read(): Int = raf.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
                override fun close() = raf.close()
            }
        }

        val uri = Uri.parse(uriOrPath)
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open input stream for $uriOrPath")
        if (offsetBytes > 0L) {
            skipFully(stream, offsetBytes)
        }
        return stream
    }

    override suspend fun computeSha256(file: File): String = withContext(Dispatchers.IO) {
        FileInputStream(file).use { LanCrypto.sha256Hex(it) }
    }

    override suspend fun finalizeReceivedFile(
        partialFile: File,
        transferId: String,
        fileName: String,
        mimeType: String,
        exportToDownloads: Boolean
    ): String = withContext(Dispatchers.IO) {
        val safeName = sanitizeFilename(fileName)
        if (exportToDownloads && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LanLink")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (insertedUri != null) {
                try {
                    resolver.openOutputStream(insertedUri)?.use { out ->
                        FileInputStream(partialFile).use { input ->
                            input.copyTo(out, bufferSize = 128 * 1024)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(insertedUri, values, null, null)
                    partialFile.delete()
                    return@withContext insertedUri.toString()
                } catch (_: Exception) {
                    resolver.delete(insertedUri, null, null)
                }
            }
        }

        val target = getReceivedMediaFile(transferId, safeName)
        if (!partialFile.renameTo(target)) {
            FileInputStream(partialFile).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                }
            }
            partialFile.delete()
        }
        target.absolutePath
    }

    override fun deleteFileQuietly(pathOrUri: String?) {
        if (pathOrUri.isNullOrBlank()) return
        runCatching {
            val file = File(pathOrUri)
            if (file.exists()) file.delete()
        }
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = stream.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    companion object {
        fun sanitizeFilename(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = base.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            return cleaned.ifBlank { "file_${System.currentTimeMillis()}" }.take(120)
        }

        fun guessMimeType(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "mp4" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "m4a", "aac" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "txt" -> "text/plain"
                else -> "application/octet-stream"
            }
        }
    }
}
