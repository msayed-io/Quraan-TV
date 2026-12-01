package com.example.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object QuranScanner {
    private const val TAG = "QuranScanner"

    // All supported audio & video container extensions
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "m4a", "aac", "ogg", "flac", "opus",
        "mp4", "m4v", "mka", "webm", "3gp", "amr", "wma",
        "aiff", "mid", "midi", "mkv", "avi", "mov", "ts"
    )

    /**
     * Scans local storage directories for Quran audio/video files.
     * 100% Offline with zero internet or mock data.
     */
    suspend fun scanDownloadFolder(context: Context): List<AudioTrack> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<AudioTrack>()
        val seenPaths = mutableSetOf<String>()
        val seenNames = mutableSetOf<String>()

        try {
            val scanDirs = mutableListOf<File>()

            // Add standard Android public directories
            try {
                scanDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                scanDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC))
                scanDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES))
                scanDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS))
            } catch (e: Exception) {
                Log.w(TAG, "Error getting public directories: ${e.message}")
            }

            // Fallback & common custom Quran folder locations
            val fallbackPaths = listOf(
                "/storage/emulated/0/Download",
                "/storage/emulated/0/Music",
                "/storage/emulated/0/Movies",
                "/storage/emulated/0/Documents",
                "/storage/emulated/0/Quran",
                "/storage/emulated/0/القرآن الكريم",
                "/sdcard/Download",
                "/sdcard/Music",
                "/sdcard/Quran"
            )

            for (path in fallbackPaths) {
                val f = File(path)
                if (f.exists() && f.isDirectory) {
                    val canonicalDir = try { f.canonicalFile } catch (e: Exception) { f }
                    if (!scanDirs.any { try { it.canonicalPath == canonicalDir.canonicalPath } catch (e: Exception) { it.absolutePath == f.absolutePath } }) {
                        scanDirs.add(canonicalDir)
                    }
                }
            }

            for (dir in scanDirs) {
                if (dir.exists() && dir.isDirectory) {
                    scanDirectory(dir, tracks, seenPaths, seenNames)
                }
            }

            // Supplement with MediaStore.Downloads on Android 10+ so Download/Quran TV items
            // created via MediaStore are always found even under strict Scoped Storage.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                scanMediaStoreDownloads(context, tracks, seenPaths, seenNames)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning storage directories: ${e.message}", e)
        }

        // Distinct strictly by file name (case-insensitive) to prevent duplicates, then sort naturally
        tracks
            .distinctBy { it.fileName.lowercase() }
            .sortedWith(
                compareBy<AudioTrack> { extractNumber(it.fileName) }
                    .thenBy { it.title }
            )
    }

    private fun scanMediaStoreDownloads(
        context: Context,
        tracks: MutableList<AudioTrack>,
        seenPaths: MutableSet<String>,
        seenNames: MutableSet<String>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.RELATIVE_PATH,
                @Suppress("DEPRECATION")
                MediaStore.Downloads.DATA
            )
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.Downloads.SIZE)
                val relCol = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                @Suppress("DEPRECATION")
                val dataCol = cursor.getColumnIndex(MediaStore.Downloads.DATA)

                while (cursor.moveToNext()) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                    val fileName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else continue
                    if (fileName.isBlank() || fileName.startsWith(".") || fileName.startsWith("._")) continue

                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    if (!AUDIO_EXTENSIONS.contains(ext)) continue

                    val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    if (sizeBytes <= 0L) continue

                    val lowerName = fileName.lowercase()
                    val rawPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val contentUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    val stablePath = rawPath.ifBlank { contentUri.toString() }

                    if (seenNames.add(lowerName)) {
                        seenPaths.add(stablePath)
                        val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
                        val parentFolder = relPath.trimEnd('/').substringAfterLast('/', "").ifBlank { null }
                        tracks.add(
                            extractMediaStoreTrackMetadata(
                                context = context,
                                contentUri = contentUri,
                                fileName = fileName,
                                filePath = stablePath,
                                sizeBytes = sizeBytes,
                                parentFolder = parentFolder
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error scanning MediaStore.Downloads: ${e.message}")
        }
    }

    private fun extractMediaStoreTrackMetadata(
        context: Context,
        contentUri: Uri,
        fileName: String,
        filePath: String,
        sizeBytes: Long,
        parentFolder: String?
    ): AudioTrack {
        var durationMs = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, contentUri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            Log.w(TAG, "Duration extraction failed for MediaStore $fileName: ${e.message}")
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        val realFileName = fileName.substringBeforeLast('.', fileName).ifBlank { fileName }
        val ext = fileName.substringAfterLast('.', "").uppercase()
        val formattedSize = AudioTrack.formatSizeBytes(sizeBytes)
        val reciterName = ReciterCategorizer.extractReciterName(fileName)

        val subtitle = if (reciterName.isNotBlank() && reciterName != "أخرى") {
            if (formattedSize.isNotBlank()) "$reciterName • $ext • $formattedSize" else "$reciterName • $ext"
        } else if (!parentFolder.isNullOrBlank() && parentFolder !in listOf("Download", "Music", "Movies", "Documents", "Quran", "sdcard", "0")) {
            if (formattedSize.isNotBlank()) "مجلد: $parentFolder • $ext • $formattedSize" else "مجلد: $parentFolder • $ext"
        } else if (formattedSize.isNotBlank()) {
            "ملف $ext • $formattedSize"
        } else {
            "ملف $ext"
        }

        return AudioTrack(
            id = "file_${filePath.hashCode()}",
            title = realFileName,
            surahNameArabic = realFileName,
            reciterOrSubtitle = subtitle,
            fileName = fileName,
            filePath = filePath,
            uri = contentUri,
            durationMs = durationMs,
            sizeBytes = sizeBytes,
            isSample = false,
            reciterName = reciterName
        )
    }

    private fun scanDirectory(
        dir: File,
        tracks: MutableList<AudioTrack>,
        seenPaths: MutableSet<String>,
        seenNames: MutableSet<String>
    ) {
        try {
            val files = dir.listFiles() ?: return
            for (file in files) {
                val fileName = file.name
                val isHiddenOrTemp = fileName.startsWith(".") || fileName.startsWith("._")

                if (file.isDirectory && !isHiddenOrTemp) {
                    // Search sub-folders inside Download folder
                    scanDirectory(file, tracks, seenPaths, seenNames)
                } else if (file.isFile && !isHiddenOrTemp && file.length() > 0) {
                    val ext = file.extension.lowercase()
                    val canonicalPath = try { file.canonicalPath } catch (e: Exception) { file.absolutePath }
                    val lowerName = fileName.lowercase()

                    if (AUDIO_EXTENSIONS.contains(ext) &&
                        seenPaths.add(canonicalPath) &&
                        seenNames.add(lowerName)
                    ) {
                        val track = extractTrackMetadata(file)
                        tracks.add(track)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error reading directory ${dir.path}: ${e.message}")
        }
    }

    private fun extractTrackMetadata(file: File): AudioTrack {
        var durationMs = 0L

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            Log.w(TAG, "Duration extraction failed for ${file.name}: ${e.message}")
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release error
            }
        }

        // Read real file name from storage with extension removed
        val realFileName = file.nameWithoutExtension.ifBlank { file.name }
        val ext = file.extension.uppercase()
        val formattedSize = AudioTrack.formatSizeBytes(file.length())
        val parentFolder = file.parentFile?.name
        val reciterName = ReciterCategorizer.extractReciterName(file.name)

        val subtitle = if (reciterName.isNotBlank() && reciterName != "أخرى") {
            if (formattedSize.isNotBlank()) "$reciterName • $ext • $formattedSize" else "$reciterName • $ext"
        } else if (!parentFolder.isNullOrBlank() && parentFolder !in listOf("Download", "Music", "Movies", "Documents", "Quran", "sdcard", "0")) {
            "مجلد: $parentFolder • $ext"
        } else if (formattedSize.isNotBlank()) {
            "ملف $ext • $formattedSize"
        } else {
            "ملف $ext"
        }

        return AudioTrack(
            id = "file_${file.absolutePath.hashCode()}",
            title = realFileName,
            surahNameArabic = realFileName,
            reciterOrSubtitle = subtitle,
            fileName = file.name,
            filePath = file.absolutePath,
            uri = Uri.fromFile(file),
            durationMs = durationMs,
            sizeBytes = file.length(),
            isSample = false,
            reciterName = reciterName
        )
    }

    private fun extractNumber(str: String): Int {
        val numStr = str.filter { it.isDigit() }
        return numStr.toIntOrNull() ?: Int.MAX_VALUE
    }
}

