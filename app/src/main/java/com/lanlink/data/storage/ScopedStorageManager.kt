package com.lanlink.data.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.lanlink.domain.model.LocalUsageSummary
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
 * - Copies user-uploaded profile photos and separate Audio/Video call background photos locally.
 * - Exports incoming media to Phone Gallery (MediaStore.Images / MediaStore.Video) or
 *   documents to Phone Files (Downloads/LanLink) based on Storage Settings.
 * - Calculates real local storage footprint for Usage History and clears local media cache safely.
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
        exportToDownloads: Boolean,
        exportToGallery: Boolean = false
    ): String
    suspend fun saveUserPickedImage(sourceUriString: String, targetName: String): String
    suspend fun exportExistingFileToDevice(sourcePathOrUri: String, fileName: String, mimeType: String): String?
    suspend fun computeDiskUsage(videoCallsCount: Int, audioCallsCount: Int): LocalUsageSummary
    suspend fun clearLocalMediaCache()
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

    private val userImagesDir: File
        get() = File(context.filesDir, "profile_and_themes").apply { mkdirs() }

    override fun getPartialTransferFile(transferId: String): File =
        File(partialDir, "${sanitizeFilename(transferId)}.part")

    override fun getVoiceNoteOutputFile(messageId: String): File =
        File(voiceNotesDir, "vn_${sanitizeFilename(messageId)}.m4a")

    override fun getVideoNoteOutputFile(messageId: String): File =
        File(videoNotesDir, "cvn_${sanitizeFilename(messageId)}.mp4")

    override fun getReceivedMediaFile(transferId: String, fileName: String): File =
        File(receivedDir, "${sanitizeFilename(transferId)}_${sanitizeFilename(fileName)}")

    override suspend fun saveUserPickedImage(sourceUriString: String, targetName: String): String =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(sourceUriString)
            val destFile = File(userImagesDir, "${sanitizeFilename(targetName)}_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Cannot read selected image")
            destFile.absolutePath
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
        exportToDownloads: Boolean,
        exportToGallery: Boolean
    ): String = withContext(Dispatchers.IO) {
        val safeName = sanitizeFilename(fileName)
        val isVisualMedia = mimeType.startsWith("image/") || mimeType.startsWith("video/")

        if (exportToGallery && isVisualMedia && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportFileToMediaStore(partialFile, safeName, mimeType, toGallery = true)?.let { uriStr ->
                partialFile.delete()
                return@withContext uriStr
            }
        }

        if (exportToDownloads && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportFileToMediaStore(partialFile, safeName, mimeType, toGallery = false)?.let { uriStr ->
                partialFile.delete()
                return@withContext uriStr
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

    override suspend fun exportExistingFileToDevice(
        sourcePathOrUri: String,
        fileName: String,
        mimeType: String
    ): String? = withContext(Dispatchers.IO) {
        val file = File(sourcePathOrUri)
        if (!file.exists()) return@withContext sourcePathOrUri
        val isVisualMedia = mimeType.startsWith("image/") || mimeType.startsWith("video/")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportFileToMediaStore(file, sanitizeFilename(fileName), mimeType, toGallery = isVisualMedia)
        } else {
            file.absolutePath
        }
    }

    override suspend fun computeDiskUsage(
        videoCallsCount: Int,
        audioCallsCount: Int
    ): LocalUsageSummary = withContext(Dispatchers.IO) {
        var mediaBytes = 0L
        var docsBytes = 0L
        var otherBytes = 0L

        receivedDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val mime = guessMimeType(file.name)
            if (mime.startsWith("image/") || mime.startsWith("video/")) {
                mediaBytes += file.length()
            } else {
                docsBytes += file.length()
            }
        }
        mediaBytes += directoryBytes(videoNotesDir)
        otherBytes += directoryBytes(voiceNotesDir) + directoryBytes(partialDir)

        val dbFile = context.getDatabasePath("lanlink_offline.db")
        val callsBytes = if (dbFile.exists()) dbFile.length() else 0L

        LocalUsageSummary(
            videoCallsCount = videoCallsCount,
            audioCallsCount = audioCallsCount,
            callsSpaceMB = bytesToMb(callsBytes),
            mediaSpaceMB = bytesToMb(mediaBytes),
            docsSpaceMB = bytesToMb(docsBytes),
            otherSpaceMB = bytesToMb(otherBytes)
        )
    }

    override suspend fun clearLocalMediaCache() = withContext(Dispatchers.IO) {
        listOf(receivedDir, partialDir, voiceNotesDir, videoNotesDir).forEach { dir ->
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    override fun deleteFileQuietly(pathOrUri: String?) {
        if (pathOrUri.isNullOrBlank()) return
        runCatching {
            val file = File(pathOrUri)
            if (file.exists()) file.delete()
        }
    }

    private fun exportFileToMediaStore(
        sourceFile: File,
        safeName: String,
        mimeType: String,
        toGallery: Boolean
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection: Uri
        val relativePath: String
        when {
            toGallery && mimeType.startsWith("image/") -> {
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                relativePath = "${Environment.DIRECTORY_PICTURES}/LanLink"
            }
            toGallery && mimeType.startsWith("video/") -> {
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                relativePath = "${Environment.DIRECTORY_MOVIES}/LanLink"
            }
            else -> {
                collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                relativePath = "${Environment.DIRECTORY_DOWNLOADS}/LanLink"
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val insertedUri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 128 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(insertedUri, values, null, null)
            insertedUri.toString()
        } catch (_: Exception) {
            resolver.delete(insertedUri, null, null)
            null
        }
    }

    private fun directoryBytes(dir: File): Long =
        dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    private fun bytesToMb(bytes: Long): Double = bytes / (1024.0 * 1024.0)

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
                "psd" -> "image/vnd.adobe.photoshop"
                "svg" -> "image/svg+xml"
                "mp4" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "m4a", "aac" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "apk" -> "application/vnd.android.package-archive"
                "txt" -> "text/plain"
                else -> "application/octet-stream"
            }
        }
    }
}
