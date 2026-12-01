package com.example

import com.example.data.QuranMediaSaver
import com.example.data.ReciterCategorizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class QuranMediaSaverTest {

    @Test
    fun sanitizeOriginalFilename_preservesArabicAndSeparatorsAndExtension() {
        val raw = "مشاري العفاسي - سورة الكهف.mp3"
        val clean = QuranMediaSaver.sanitizeOriginalFilename(raw)
        assertEquals("مشاري العفاسي - سورة الكهف.mp3", clean)
        // Verify ReciterCategorizer still extracts reciter cleanly from saved name
        assertEquals("مشاري العفاسي", ReciterCategorizer.extractReciterName(clean))
    }

    @Test
    fun sanitizeOriginalFilename_stripsPathsAndIllegalCharsOnly() {
        val raw = "/storage/emulated/0/Music/001 - الحصري: الفاتحة?.flac"
        val clean = QuranMediaSaver.sanitizeOriginalFilename(raw)
        assertEquals("001 - الحصري_ الفاتحة_.flac", clean)
    }

    @Test
    fun resolveUniqueFileName_keepsOriginalWhenFreeAndIncrementsOnCollision() {
        val existing = setOf("سورة الملك.mp3", "سورة الملك (1).mp3")
        val unique = QuranMediaSaver.resolveUniqueFileName("سورة الملك.mp3") { candidate ->
            existing.contains(candidate)
        }
        assertEquals("سورة الملك (2).mp3", unique)

        val untouched = QuranMediaSaver.resolveUniqueFileName("سورة الرحمن.m4a") { candidate ->
            existing.contains(candidate)
        }
        assertEquals("سورة الرحمن.m4a", untouched)
    }

    @Test
    fun guessAudioMimeType_mapsCommonAudioExtensions() {
        assertEquals("audio/mpeg", QuranMediaSaver.guessAudioMimeType("test.MP3"))
        assertEquals("audio/mp4", QuranMediaSaver.guessAudioMimeType("test.m4a"))
        assertEquals("audio/flac", QuranMediaSaver.guessAudioMimeType("test.flac"))
        assertEquals("audio/ogg", QuranMediaSaver.guessAudioMimeType("test.opus"))
        assertEquals("audio/wav", QuranMediaSaver.guessAudioMimeType("test.wav"))
    }

    @Test
    fun copyStreamBounded_preservesExactBytesId3AndEmbeddedArtwork() {
        // Synthetic ID3v2 header + APIC artwork signature + MP3 frames
        val payload = byteArrayOf(
            0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x20,
            0x41, 0x50, 0x49, 0x43, 0x7F, 0x00, -1, -40, -1, -32,
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x7F
        )
        val input = ByteArrayInputStream(payload + byteArrayOf(0x01, 0x02, 0x03))
        val output = ByteArrayOutputStream()

        val copied = QuranMediaSaver.copyStreamBounded(input, output, payload.size.toLong())

        assertEquals(payload.size.toLong(), copied)
        assertArrayEquals(payload, output.toByteArray())
    }

    @Test
    fun saveStream_tempModeSavesExactBytesWithoutTimestampForDisplayName() {
        val tempDir = createTempDirCompat()
        try {
            val payload = "ID3-TEST-AUDIO-BYTES-1234567890".toByteArray()
            val result = QuranMediaSaver.saveStream(
                context = null,
                cacheDir = tempDir,
                rawIn = ByteArrayInputStream(payload),
                contentLength = payload.size.toLong(),
                originalFilename = "المنشاوي - سورة ق.mp3",
                savePermanently = false
            )

            assertEquals("المنشاوي - سورة ق.mp3", result.displayFileName)
            assertEquals(false, result.savedPermanently)
            assertTrue(result.file?.exists() == true)
            assertArrayEquals(payload, result.file!!.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun createTempDirCompat(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "quran_saver_test_${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }
}
