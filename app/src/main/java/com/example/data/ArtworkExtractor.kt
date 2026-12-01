package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class RawArtworkData(
    val bytes: ByteArray,
    val mimeType: String
)

/**
 * Smart Embedded Album Art & Frame Extractor for Audio & Video Files.
 *
 * Tuned for both crisp TV rendering and 1GB RAM stability:
 * 1. Decodes embedded covers in full 32-bit ARGB_8888 (eliminates RGB_565 color banding/haze).
 * 2. Preserves native artwork resolution up to 720px without premature power-of-2 crushing.
 * 3. Byte-bounded LRU cache (~12 MB) keyed by path + file size/timestamp to prevent stale art.
 * 4. Exposes raw embedded bytes via [getRawArtworkBytes] for lossless phone companion serving.
 */
object ArtworkExtractor {
    private const val TAG = "ArtworkExtractor"
    private const val DEFAULT_MAX_DIMENSION = 720
    private const val CACHE_SIZE_KB = 12 * 1024

    // Bounded 12 MB LRU cache in KB to keep 1GB RAM Android TV devices safe while holding sharp covers
    private val bitmapCache = object : LruCache<String, Bitmap>(CACHE_SIZE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    internal fun detectImageMimeType(bytes: ByteArray): String {
        if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte()
        ) {
            return "image/gif"
        }
        return "image/jpeg"
    }

    private fun buildCacheKey(filePath: String, uri: Uri?, maxDimension: Int): String {
        val base = filePath.ifBlank { uri?.toString().orEmpty() }
        if (base.isBlank()) return ""
        val file = if (filePath.isNotBlank()) File(filePath) else null
        val fingerprint = if (file != null && file.exists()) {
            "${file.length()}|${file.lastModified()}"
        } else {
            "uri"
        }
        return "$base|$fingerprint|$maxDimension"
    }

    private fun configureRetriever(
        retriever: MediaMetadataRetriever,
        context: Context?,
        filePath: String,
        uri: Uri?
    ): Boolean {
        if (filePath.isNotBlank() && File(filePath).canRead()) {
            try {
                retriever.setDataSource(filePath)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Direct path artwork open failed for $filePath: ${e.message}")
            }
        }
        if (context != null && uri != null) {
            try {
                retriever.setDataSource(context, uri)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Uri artwork open failed for $uri: ${e.message}")
            }
        }
        if (filePath.isNotBlank()) {
            try {
                retriever.setDataSource(filePath)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Fallback path artwork open failed for $filePath: ${e.message}")
            }
        }
        return false
    }

    private fun decodeSharpBitmap(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)

        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) {
            return null
        }

        // Only step down in power-of-2 when the next step stays >= maxDimension
        var inSampleSize = 1
        if (boundsOptions.outWidth > maxDimension || boundsOptions.outHeight > maxDimension) {
            while ((boundsOptions.outWidth / (inSampleSize * 2)) >= maxDimension &&
                (boundsOptions.outHeight / (inSampleSize * 2)) >= maxDimension
            ) {
                inSampleSize *= 2
            }
        }

        val decodeOptions = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inDither = false
        }

        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) ?: return null
        return scaleDownIfNeeded(decoded, maxDimension)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        if (bitmap.width <= maxDimension && bitmap.height <= maxDimension) {
            return bitmap
        }
        val scale = maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height)
        val scaledW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaledBitmap = Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        if (scaledBitmap != bitmap) {
            bitmap.recycle()
        }
        return scaledBitmap
    }

    suspend fun getArtwork(
        filePath: String,
        context: Context? = null,
        uri: Uri? = null,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cacheKey = buildCacheKey(filePath, uri, maxDimension)
        if (cacheKey.isBlank()) return@withContext null

        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        var bitmap: Bitmap? = null
        val retriever = MediaMetadataRetriever()

        try {
            if (!configureRetriever(retriever, context, filePath, uri)) {
                return@withContext null
            }

            // 1. Try embedded picture (Audio MP3, M4A, FLAC, AAC, OGG album art)
            val embeddedPicture = retriever.embeddedPicture
            if (embeddedPicture != null && embeddedPicture.isNotEmpty()) {
                bitmap = decodeSharpBitmap(embeddedPicture, maxDimension)
            }

            // 2. Try video frame extraction (MP4, MKV, WEBM, 3GP, M4V video thumbnails)
            if (bitmap == null) {
                try {
                    val frame = if (Build.VERSION.SDK_INT >= 28) {
                        retriever.getScaledFrameAtTime(
                            -1,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            maxDimension,
                            maxDimension
                        )
                    } else {
                        retriever.getFrameAtTime()
                    }
                    if (frame != null) {
                        bitmap = scaleDownIfNeeded(frame, maxDimension)
                    }
                } catch (_: Exception) {
                    // Frame extraction not applicable or failed
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error extracting artwork for $cacheKey: ${e.message}")
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore release error
            }
        }

        if (bitmap != null && !bitmap.isRecycled) {
            bitmapCache.put(cacheKey, bitmap)
        }

        return@withContext bitmap
    }

    fun getRawArtworkBytes(
        context: Context? = null,
        filePath: String,
        uri: Uri? = null
    ): RawArtworkData? {
        if (filePath.isBlank() && uri == null) return null
        val retriever = MediaMetadataRetriever()
        try {
            if (!configureRetriever(retriever, context, filePath, uri)) {
                return null
            }

            val embeddedPicture = retriever.embeddedPicture
            if (embeddedPicture != null && embeddedPicture.isNotEmpty()) {
                return RawArtworkData(
                    bytes = embeddedPicture,
                    mimeType = detectImageMimeType(embeddedPicture)
                )
            }

            // Fallback for video tracks without embedded APIC tags: crisp 720px JPEG frame
            val frame = try {
                if (Build.VERSION.SDK_INT >= 28) {
                    retriever.getScaledFrameAtTime(
                        -1,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        DEFAULT_MAX_DIMENSION,
                        DEFAULT_MAX_DIMENSION
                    )
                } else {
                    retriever.getFrameAtTime()?.let { scaleDownIfNeeded(it, DEFAULT_MAX_DIMENSION) }
                }
            } catch (_: Exception) {
                null
            } ?: return null

            return try {
                val out = ByteArrayOutputStream()
                frame.compress(Bitmap.CompressFormat.JPEG, 90, out)
                RawArtworkData(bytes = out.toByteArray(), mimeType = "image/jpeg")
            } finally {
                if (!frame.isRecycled) {
                    frame.recycle()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error extracting raw artwork bytes for $filePath: ${e.message}")
            return null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore
            }
        }
    }
}
