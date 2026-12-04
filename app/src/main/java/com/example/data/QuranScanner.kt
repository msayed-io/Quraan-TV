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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object QuranScanner {
    private const val TAG = "QuranScanner"
    private const val CACHE_FILE_NAME = "quran_library_index_v1.json"

    // All supported audio & video container extensions
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "m4a", "aac", "ogg", "flac", "opus",
        "mp4", "m4v", "mka", "webm", "3gp", "amr", "wma",
        "aiff", "mid", "midi", "mkv", "avi", "mov", "ts"
    )

    /**
     * Loads the cached library index in a few milliseconds so the UI opens immediately
     * without waiting for storage directory traversal or MediaMetadataRetriever decoding.
     */
    suspend fun loadCachedLibrary(context: Context): List<AudioTrack> = withContext(Dispatchers.IO) {
        try {
            val cacheFile = File(context.filesDir, CACHE_FILE_NAME)
            if (!cacheFile.exists() || cacheFile.length() <= 2L) return@withContext emptyList()
            val rawJson = cacheFile.readText(Charsets.UTF_8)
            val parsed = deserializeTracksJson(rawJson)
            // Keep content:// items or files still present on disk
            parsed.filter { track ->
                track.uri?.scheme == "content" ||
                    (track.filePath.isNotBlank() && File(track.filePath).exists())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read cached library index: ${e.message}")
            emptyList()
        }
    }

    suspend fun saveLibraryCache(context: Context, tracks: List<AudioTrack>) = withContext(Dispatchers.IO) {
        try {
            val tmpFile = File(context.filesDir, "$CACHE_FILE_NAME.tmp")
            val targetFile = File(context.filesDir, CACHE_FILE_NAME)
            tmpFile.writeText(serializeTracksJson(tracks), Charsets.UTF_8)
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save cached library index: ${e.message}")
        }
    }

    internal fun serializeTracksJson(tracks: List<AudioTrack>): String {
        val arr = JSONArray()
        for (t in tracks) {
            val obj = JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("surahNameArabic", t.surahNameArabic)
                put("reciterOrSubtitle", t.reciterOrSubtitle)
                put("fileName", t.fileName)
                put("filePath", t.filePath)
                put("uri", t.uri?.toString() ?: "")
                put("durationMs", t.durationMs)
                put("sizeBytes", t.sizeBytes)
                put("lastModifiedMs", t.lastModifiedMs)
                put("reciterName", t.reciterName)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    internal fun deserializeTracksJson(rawJson: String): List<AudioTrack> {
        if (rawJson.isBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val result = ArrayList<AudioTrack>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val uriStr = obj.optString("uri", "")
            val uri = if (uriStr.isNotBlank()) Uri.parse(uriStr) else null
            val path = obj.optString("filePath", "")
            val fileName = obj.optString("fileName", "")
            if (path.isBlank() && uri == null) continue
            result.add(
                AudioTrack(
                    id = obj.optString("id", "file_${path.hashCode()}"),
                    title = obj.optString("title", fileName),
                    surahNameArabic = obj.optString("surahNameArabic", fileName),
                    reciterOrSubtitle = obj.optString("reciterOrSubtitle", ""),
                    fileName = fileName,
                    filePath = path,
                    uri = uri,
                    durationMs = obj.optLong("durationMs", 0L),
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    lastModifiedMs = obj.optLong("lastModifiedMs", 0L),
                    reciterName = obj.optString("reciterName", "")
                )
            )
        }
        return result
    }

    /**
     * Incrementally scans local storage directories for Quran audio/video files.
     * Reuses cached metadata whenever path + sizeBytes + lastModifiedMs match, avoiding
     * expensive MediaMetadataRetriever file opens on unchanged tracks.
     */
    suspend fun scanDownloadFolder(
        context: Context,
        cachedTracks: List<AudioTrack> = emptyList()
    ): List<AudioTrack> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<AudioTrack>()
        val seenPaths = mutableSetOf<String>()
        val seenNames = mutableSetOf<String>()
        val cachedByPath = cachedTracks.associateBy { it.filePath }
        val cachedByName = cachedTracks.associateBy { it.fileName.lowercase() }

        try {
            val scanDirs = mutableListOf<File>()
            val seenCanonicalDirs = mutableSetOf<String>()

            fun addDirIfUnique(dir: File?) {
                if (dir == null || !dir.exists() || !dir.isDirectory) return
                val canonical = try { dir.canonicalFile } catch (_: Exception) { dir }
                val key = canonical.absolutePath
                if (seenCanonicalDirs.add(key)) {
                    scanDirs.add(canonical)
                }
            }

            try {
                addDirIfUnique(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                addDirIfUnique(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC))
                addDirIfUnique(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES))
                addDirIfUnique(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS))
            } catch (e: Exception) {
                Log.w(TAG, "Error getting public directories: ${e.message}")
            }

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
                addDirIfUnique(File(path))
            }

            for (dir in scanDirs) {
                scanDirectory(dir, tracks, seenPaths, seenNames, cachedByPath, cachedByName)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                scanMediaStoreDownloads(context, tracks, seenPaths, seenNames, cachedByPath, cachedByName)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning storage directories: ${e.message}", e)
        }

        val sorted = tracks
            .distinctBy { it.fileName.lowercase() }
            .sortedWith(
                compareBy<AudioTrack> { extractNumber(it.fileName) }
                    .thenBy { it.title }
            )

        // Persist updated index immediately for near-instant subsequent launches
        saveLibraryCache(context, sorted)
        sorted
    }

    private fun scanMediaStoreDownloads(
        context: Context,
        tracks: MutableList<AudioTrack>,
        seenPaths: MutableSet<String>,
        seenNames: MutableSet<String>,
        cachedByPath: Map<String, AudioTrack>,
        cachedByName: Map<String, AudioTrack>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED,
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
                val modCol = cursor.getColumnIndex(MediaStore.Downloads.DATE_MODIFIED)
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

                    val dateModifiedMs = if (modCol >= 0) cursor.getLong(modCol) * 1000L else 0L
                    val lowerName = fileName.lowercase()
                    val rawPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val contentUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    val stablePath = rawPath.ifBlank { contentUri.toString() }

                    if (seenNames.add(lowerName)) {
                        seenPaths.add(stablePath)

                        // Incremental cache hit: skip expensive MediaMetadataRetriever when unchanged
                        val cached = (cachedByPath[stablePath] ?: cachedByName[lowerName])?.takeIf {
                            it.sizeBytes == sizeBytes &&
                                it.durationMs > 0L &&
                                (it.lastModifiedMs == dateModifiedMs || dateModifiedMs == 0L)
                        }
                        if (cached != null) {
                            tracks.add(cached.copy(uri = contentUri))
                            continue
                        }

                        val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
                        val parentFolder = relPath.trimEnd('/').substringAfterLast('/', "").ifBlank { null }
                        tracks.add(
                            extractMediaStoreTrackMetadata(
                                context = context,
                                contentUri = contentUri,
                                fileName = fileName,
                                filePath = stablePath,
                                sizeBytes = sizeBytes,
                                lastModifiedMs = dateModifiedMs,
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
        lastModifiedMs: Long,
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
            lastModifiedMs = lastModifiedMs,
            reciterName = reciterName
        )
    }

    private fun scanDirectory(
        dir: File,
        tracks: MutableList<AudioTrack>,
        seenPaths: MutableSet<String>,
        seenNames: MutableSet<String>,
        cachedByPath: Map<String, AudioTrack>,
        cachedByName: Map<String, AudioTrack>
    ) {
        try {
            val files = dir.listFiles() ?: return
            for (file in files) {
                val fileName = file.name
                val isHiddenOrTemp = fileName.startsWith(".") || fileName.startsWith("._")

                if (file.isDirectory && !isHiddenOrTemp) {
                    scanDirectory(file, tracks, seenPaths, seenNames, cachedByPath, cachedByName)
                } else if (file.isFile && !isHiddenOrTemp && file.length() > 0) {
                    val ext = file.extension.lowercase()
                    val canonicalPath = try { file.canonicalPath } catch (_: Exception) { file.absolutePath }
                    val lowerName = fileName.lowercase()

                    if (AUDIO_EXTENSIONS.contains(ext) &&
                        seenPaths.add(canonicalPath) &&
                        seenNames.add(lowerName)
                    ) {
                        val sizeBytes = file.length()
                        val lastMod = file.lastModified()
                        // Incremental cache hit: skip MediaMetadataRetriever if unchanged on disk
                        val cached = (cachedByPath[canonicalPath]
                            ?: cachedByPath[file.absolutePath]
                            ?: cachedByName[lowerName])?.takeIf {
                            it.sizeBytes == sizeBytes &&
                                it.lastModifiedMs == lastMod &&
                                it.durationMs > 0L
                        }

                        val track = if (cached != null) {
                            cached.copy(
                                filePath = file.absolutePath,
                                uri = Uri.fromFile(file)
                            )
                        } else {
                            extractTrackMetadata(file)
                        }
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
            } catch (_: Exception) {
            }
        }

        val realFileName = file.nameWithoutExtension.ifBlank { file.name }
        val ext = file.extension.uppercase()
        val sizeBytes = file.length()
        val formattedSize = AudioTrack.formatSizeBytes(sizeBytes)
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
            sizeBytes = sizeBytes,
            lastModifiedMs = file.lastModified(),
            reciterName = reciterName
        )
    }

    private fun extractNumber(str: String): Int {
        val numStr = str.filter { it.isDigit() }
        return numStr.toIntOrNull() ?: Int.MAX_VALUE
    }
}
