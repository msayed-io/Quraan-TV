package com.example.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URLConnection

data class SavedAudioResult(
    val file: File?,
    val uri: Uri?,
    val displayFileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val savedPermanently: Boolean,
    val folderLabel: String,
    val warningMessage: String? = null
)

data class RenamedTrackResult(
    val fileName: String,
    val filePath: String,
    val uri: Uri?,
    val title: String,
    val reciterName: String,
    val subtitle: String,
    val lastModifiedMs: Long
)

/**
 * Handles saving or temporary caching of Quran audio files sent from a companion phone.
 *
 * Strictly copies raw streams byte-for-byte with a 64KB buffer (safe for 1GB RAM Android TV)
 * so original audio encoding, ID3 metadata tags, and embedded album artwork remain 100% intact.
 */
object QuranMediaSaver {

    private const val TAG = "QuranMediaSaver"
    const val ORGANIZED_FOLDER_NAME = "Quran TV"
    const val SUBFOLDER_DISPLAY_PATH = "Download/Quran TV"
    private const val STREAM_BUFFER_SIZE = 64 * 1024

    private val ILLEGAL_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    /**
     * Preserves original Arabic/English filename, spaces, hyphens, and extension while removing
     * only filesystem-forbidden characters. Never prepends timestamps.
     */
    fun sanitizeOriginalFilename(rawName: String): String {
        val baseOnly = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(ILLEGAL_FILENAME_CHARS, "_")
            .trim()
            .trimEnd('.', ' ')

        if (baseOnly.isBlank()) return "quran_audio.mp3"
        return if (baseOnly.startsWith(".")) "audio$baseOnly" else baseOnly
    }

    /**
     * Resolves duplicate filenames cleanly without overwriting existing files:
     * e.g., "Al-Kahf.mp3" -> "Al-Kahf (1).mp3".
     */
    fun resolveUniqueFileName(desiredName: String, existsCheck: (String) -> Boolean): String {
        val clean = sanitizeOriginalFilename(desiredName)
        if (!existsCheck(clean)) return clean

        val dotIdx = clean.lastIndexOf('.')
        val hasExt = dotIdx > 0 && dotIdx < clean.length - 1
        val base = if (hasExt) clean.substring(0, dotIdx) else clean
        val ext = if (hasExt) clean.substring(dotIdx) else ""

        for (index in 1..999) {
            val candidate = "$base ($index)$ext"
            if (!existsCheck(candidate)) {
                return candidate
            }
        }
        return "$base (${System.currentTimeMillis()})$ext"
    }

    fun guessAudioMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a", "mp4", "m4v" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "webm" -> "audio/webm"
            "3gp" -> "audio/3gpp"
            "amr" -> "audio/amr"
            "wma" -> "audio/x-ms-wma"
            "mka", "mkv" -> "audio/x-matroska"
            else -> URLConnection.guessContentTypeFromName(fileName) ?: "audio/mpeg"
        }
    }

    fun hasWritePermissionForDownloads(context: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun getAvailableDownloadSpaceBytes(context: Context): Long {
        return try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val statDir = if (dir != null && dir.exists()) dir else context.filesDir
            val stat = StatFs(statDir.absolutePath)
            stat.availableBytes
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query free Download space: ${e.message}")
            -1L
        }
    }

    fun saveStream(
        context: Context?,
        cacheDir: File?,
        rawIn: InputStream,
        contentLength: Long,
        originalFilename: String,
        savePermanently: Boolean
    ): SavedAudioResult {
        val cleanName = sanitizeOriginalFilename(originalFilename)

        if (!savePermanently || context == null) {
            return saveToCache(cacheDir, rawIn, contentLength, cleanName, warningMessage = null)
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStoreDownloads(context, rawIn, contentLength, cleanName)
            } else {
                saveViaLegacyDownloadsDir(context, cacheDir, rawIn, contentLength, cleanName)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Permanent save failed for $cleanName: ${e.message}", e)
            throw e
        }
    }

    private fun saveToCache(
        cacheDir: File?,
        rawIn: InputStream,
        contentLength: Long,
        cleanName: String,
        warningMessage: String?
    ): SavedAudioResult {
        val targetDir = if (cacheDir != null) {
            File(cacheDir, "casted_audios").apply { if (!exists()) mkdirs() }
        } else {
            File.createTempFile("casted_", "_dir").parentFile ?: File("/tmp")
        }

        val destFile = File(targetDir, "${System.currentTimeMillis()}_$cleanName")
        val bytesCopied = destFile.outputStream().buffered().use { fos ->
            copyStreamBounded(rawIn, fos, contentLength)
        }

        if (bytesCopied <= 0L) {
            destFile.delete()
            throw IllegalStateException("الملف المستلم فارغ أو تعذر قراءته")
        }

        return SavedAudioResult(
            file = destFile,
            uri = safeFileUri(destFile),
            displayFileName = cleanName,
            filePath = destFile.absolutePath,
            sizeBytes = bytesCopied,
            savedPermanently = false,
            folderLabel = "تشغيل مؤقت",
            warningMessage = warningMessage
        )
    }

    private fun saveViaLegacyDownloadsDir(
        context: Context,
        cacheDir: File?,
        rawIn: InputStream,
        contentLength: Long,
        cleanName: String
    ): SavedAudioResult {
        if (!hasWritePermissionForDownloads(context)) {
            return saveToCache(
                cacheDir = cacheDir,
                rawIn = rawIn,
                contentLength = contentLength,
                cleanName = cleanName,
                warningMessage = "تم التشغيل مؤقتاً — يرجى منح إذن التخزين على التلفاز للحفظ في Download/Quran TV"
            )
        }

        val organizedDir = resolveLegacyDownloadSubfolder()
        if (!organizedDir.exists() && !organizedDir.mkdirs()) {
            return saveToCache(
                cacheDir = cacheDir,
                rawIn = rawIn,
                contentLength = contentLength,
                cleanName = cleanName,
                warningMessage = "تعذر إنشاء مجلد Download/Quran TV؛ تم التشغيل مؤقتاً"
            )
        }

        val finalName = resolveUniqueFileName(cleanName) { candidate ->
            File(organizedDir, candidate).exists()
        }
        val destFile = File(organizedDir, finalName)

        val bytesCopied = destFile.outputStream().buffered().use { fos ->
            copyStreamBounded(rawIn, fos, contentLength)
        }

        if (bytesCopied <= 0L) {
            destFile.delete()
            throw IllegalStateException("الملف المستلم فارغ أو تعذر حفظه")
        }

        try {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(guessAudioMimeType(finalName)),
                null
            )
        } catch (e: Exception) {
            Log.w(TAG, "MediaScanner notify skipped: ${e.message}")
        }

        return SavedAudioResult(
            file = destFile,
            uri = safeFileUri(destFile),
            displayFileName = finalName,
            filePath = destFile.absolutePath,
            sizeBytes = bytesCopied,
            savedPermanently = true,
            folderLabel = SUBFOLDER_DISPLAY_PATH
        )
    }

    private fun resolveLegacyDownloadSubfolder(): File {
        val candidates = listOfNotNull(
            try {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            } catch (_: Exception) {
                null
            },
            File("/storage/emulated/0/Download"),
            File("/sdcard/Download")
        )
        for (base in candidates) {
            val target = File(base, ORGANIZED_FOLDER_NAME)
            if ((target.exists() && target.isDirectory && target.canWrite()) ||
                (base.exists() && base.canWrite() && target.mkdirs())
            ) {
                return target
            }
        }
        val defaultBase = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(defaultBase, ORGANIZED_FOLDER_NAME)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStoreDownloads(
        context: Context,
        rawIn: InputStream,
        contentLength: Long,
        cleanName: String
    ): SavedAudioResult {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$ORGANIZED_FOLDER_NAME"
        val existingNames = queryMediaStoreDownloadNames(context)

        val publicSubfolder = try {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), ORGANIZED_FOLDER_NAME)
        } catch (_: Exception) {
            null
        }

        val finalName = resolveUniqueFileName(cleanName) { candidate ->
            existingNames.contains(candidate.lowercase()) ||
                (publicSubfolder != null && File(publicSubfolder, candidate).exists())
        }

        val mimeType = guessAudioMimeType(finalName)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, finalName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("تعذر إنشاء ملف جديد داخل Download/Quran TV")

        val bytesCopied: Long
        try {
            bytesCopied = resolver.openOutputStream(itemUri, "w")?.buffered()?.use { os ->
                copyStreamBounded(rawIn, os, contentLength)
            } ?: throw IllegalStateException("تعذر فتح مسار الكتابة في Download/Quran TV")

            if (bytesCopied <= 0L) {
                throw IllegalStateException("الملف المستلم فارغ أو تعذر حفظه")
            }

            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
        } catch (e: Exception) {
            try {
                resolver.delete(itemUri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }

        val resolvedDiskFile = resolveFileFromMediaStoreUri(context, itemUri, finalName)
        val stablePath = resolvedDiskFile?.absolutePath ?: itemUri.toString()

        return SavedAudioResult(
            file = resolvedDiskFile,
            uri = itemUri,
            displayFileName = finalName,
            filePath = stablePath,
            sizeBytes = bytesCopied,
            savedPermanently = true,
            folderLabel = SUBFOLDER_DISPLAY_PATH
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryMediaStoreDownloadNames(context: Context): Set<String> {
        val names = mutableSetOf<String>()
        try {
            val projection = arrayOf(
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.RELATIVE_PATH
            )
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                val pathCol = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val rel = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    if (name.isNotBlank() && rel.contains(ORGANIZED_FOLDER_NAME, ignoreCase = true)) {
                        names.add(name.lowercase())
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying MediaStore.Downloads names: ${e.message}")
        }
        return names
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun resolveFileFromMediaStoreUri(context: Context, uri: Uri, fileName: String): File? {
        try {
            @Suppress("DEPRECATION")
            val dataColName = MediaStore.Downloads.DATA
            context.contentResolver.query(uri, arrayOf(dataColName), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(dataColName)
                    if (idx >= 0) {
                        val path = cursor.getString(idx)
                        if (!path.isNullOrBlank()) {
                            val f = File(path)
                            if (f.exists()) return f
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        val fallback = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "$ORGANIZED_FOLDER_NAME/$fileName"
        )
        return if (fallback.exists()) fallback else null
    }

    private fun safeFileUri(file: File): Uri? {
        return try {
            Uri.fromFile(file)
        } catch (_: Throwable) {
            null
        }
    }

    internal fun copyStreamBounded(input: InputStream, output: OutputStream, contentLength: Long): Long {
        var bytesReadTotal = 0L
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        while (contentLength <= 0L || bytesReadTotal < contentLength) {
            val toRead = if (contentLength > 0L) {
                minOf(buffer.size.toLong(), contentLength - bytesReadTotal).toInt()
            } else {
                buffer.size
            }
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            output.write(buffer, 0, read)
            bytesReadTotal += read
        }
        output.flush()
        return bytesReadTotal
    }

    /**
     * Composes a clean audio filename preserving original extension from [surahTitleInput]
     * and optional [reciterInput], so ReciterCategorizer & QuranScanner reflect edits cleanly.
     */
    fun buildRenamedFileName(
        originalFileName: String,
        surahTitleInput: String,
        reciterInput: String?
    ): String {
        val ext = originalFileName.substringAfterLast('.', "").trim()
        val cleanTitle = surahTitleInput
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(ILLEGAL_FILENAME_CHARS, " ")
            .trim()
            .trimEnd('.')
        val cleanReciter = reciterInput
            ?.replace(ILLEGAL_FILENAME_CHARS, " ")
            ?.trim()
            ?.trim('-', '_', '–', '—', '|', '.')
            ?.takeIf { it.isNotBlank() && it != "أخرى" }

        val combinedBase = when {
            !cleanReciter.isNullOrBlank() && cleanTitle.isNotBlank() -> {
                if (cleanTitle.contains(" - ") || cleanTitle.startsWith("$cleanReciter ")) {
                    cleanTitle
                } else {
                    "$cleanReciter - $cleanTitle"
                }
            }
            cleanTitle.isNotBlank() -> cleanTitle
            !cleanReciter.isNullOrBlank() -> cleanReciter
            else -> originalFileName.substringBeforeLast('.', originalFileName)
        }

        val withExt = if (ext.isNotBlank() && !combinedBase.endsWith(".$ext", ignoreCase = true)) {
            "$combinedBase.$ext"
        } else {
            combinedBase
        }
        return sanitizeOriginalFilename(withExt)
    }

    /**
     * Renames a Quran audio track on disk and/or MediaStore cleanly while preserving extension & metadata.
     */
    fun renameTrackFile(
        context: Context,
        track: AudioTrack,
        surahTitleInput: String,
        reciterInput: String? = null
    ): RenamedTrackResult {
        val desiredFileName = buildRenamedFileName(track.fileName, surahTitleInput, reciterInput)
        if (desiredFileName.isBlank()) {
            throw IllegalArgumentException("يرجى كتابة اسم صالح")
        }

        var updatedFilePath = track.filePath
        var updatedUri = track.uri
        var updatedLastMod = System.currentTimeMillis()
        var finalFileName = desiredFileName
        var renamedSucceeded = false

        val sourceFile = track.filePath.takeIf { it.isNotBlank() && !it.startsWith("content://") }?.let { File(it) }
        if (sourceFile != null && sourceFile.exists()) {
            val parentDir = sourceFile.parentFile
            if (parentDir != null) {
                finalFileName = if (desiredFileName.equals(sourceFile.name, ignoreCase = true) && desiredFileName == sourceFile.name) {
                    desiredFileName
                } else {
                    resolveUniqueFileName(desiredFileName) { candidate ->
                        !candidate.equals(sourceFile.name, ignoreCase = false) && File(parentDir, candidate).exists()
                    }
                }
                val destFile = File(parentDir, finalFileName)
                if (destFile.absolutePath == sourceFile.absolutePath || sourceFile.renameTo(destFile)) {
                    renamedSucceeded = true
                    updatedFilePath = destFile.absolutePath
                    updatedUri = safeFileUri(destFile) ?: track.uri
                    updatedLastMod = destFile.lastModified().takeIf { it > 0L } ?: updatedLastMod

                    // Sync MediaStore display name if this item came with a content:// URI
                    if (track.uri?.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        try {
                            val cv = ContentValues().apply {
                                put(MediaStore.Downloads.DISPLAY_NAME, finalFileName)
                            }
                            context.contentResolver.update(track.uri, cv, null, null)
                            updatedUri = track.uri
                        } catch (_: Exception) {
                        }
                    }

                    try {
                        MediaScannerConnection.scanFile(
                            context,
                            arrayOf(destFile.absolutePath),
                            arrayOf(guessAudioMimeType(finalFileName)),
                            null
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        }

        // Fallback to MediaStore ContentResolver update if direct File.renameTo was blocked (Scoped Storage)
        if (!renamedSucceeded && track.uri?.scheme == "content") {
            try {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, desiredFileName)
                }
                val rows = context.contentResolver.update(track.uri, cv, null, null)
                if (rows > 0) {
                    renamedSucceeded = true
                    finalFileName = desiredFileName
                    updatedUri = track.uri
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        resolveFileFromMediaStoreUri(context, track.uri, finalFileName)?.let { resolved ->
                            updatedFilePath = resolved.absolutePath
                            updatedLastMod = resolved.lastModified().takeIf { it > 0L } ?: updatedLastMod
                        }
                    }
                }
            } catch (se: SecurityException) {
                throw IllegalStateException("نظام الأندرويد يمنع تعديل ملفات تطبيق آخر مباشرة")
            } catch (e: Exception) {
                Log.w(TAG, "ContentResolver rename failed: ${e.message}")
            }
        }

        if (!renamedSucceeded) {
            throw IllegalStateException("تعذر إعادة تسمية الملف على وحدة التخزين")
        }

        val cleanDisplayBase = finalFileName.substringBeforeLast('.', finalFileName).ifBlank { finalFileName }
        val resolvedReciter = reciterInput
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "أخرى" }
            ?: ReciterCategorizer.extractReciterName(finalFileName)
        val ext = finalFileName.substringAfterLast('.', "").uppercase()
        val formattedSize = AudioTrack.formatSizeBytes(track.sizeBytes)
        val newSubtitle = buildList {
            if (resolvedReciter.isNotBlank() && resolvedReciter != "أخرى") add(resolvedReciter)
            if (ext.isNotBlank()) add(ext)
            if (formattedSize.isNotBlank()) add(formattedSize)
        }.joinToString(" • ").ifBlank { track.reciterOrSubtitle }

        return RenamedTrackResult(
            fileName = finalFileName,
            filePath = updatedFilePath,
            uri = updatedUri,
            title = cleanDisplayBase,
            reciterName = resolvedReciter,
            subtitle = newSubtitle,
            lastModifiedMs = updatedLastMod
        )
    }

    /**
     * Permanently deletes a Quran audio file from disk and/or MediaStore.
     */
    fun deleteTrackFile(context: Context, track: AudioTrack) {
        var deletedSomething = false
        var securityBlocked = false

        val diskFile = track.filePath.takeIf { it.isNotBlank() && !it.startsWith("content://") }?.let { File(it) }
        if (diskFile != null) {
            if (!diskFile.exists()) {
                deletedSomething = true
            } else if (diskFile.delete()) {
                deletedSomething = true
                try {
                    MediaScannerConnection.scanFile(context, arrayOf(diskFile.absolutePath), null, null)
                } catch (_: Exception) {
                }
            }
        }

        if (track.uri?.scheme == "content") {
            try {
                val rows = context.contentResolver.delete(track.uri, null, null)
                if (rows > 0) deletedSomething = true
            } catch (_: SecurityException) {
                securityBlocked = true
            } catch (e: Exception) {
                Log.w(TAG, "ContentResolver delete failed: ${e.message}")
            }
        }

        val stillExistsOnDisk = diskFile != null && diskFile.exists()
        if (!deletedSomething || stillExistsOnDisk) {
            if (securityBlocked) {
                throw IllegalStateException("النظام يمنع حذف ملفات خارجية لم يرسلها التطبيق")
            }
            throw IllegalStateException("تعذر حذف الملف من وحدة التخزين")
        }
    }
}
