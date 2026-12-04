package com.example

import com.example.data.ArtworkExtractor
import com.example.player.LocalHttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHttpServerHtmlTest {

    @Test
    fun `remote html page preserves exact design elements and specular rim`() {
        val html = LocalHttpServer.HTML_REMOTE_PAGE
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<html lang=\"ar\" dir=\"rtl\">"))
        assertTrue(html.contains(".progressive-blur"))
        assertTrue(html.contains(".qf-specular-rim"))
        assertTrue(html.contains("function rasterRim"))
        assertTrue(html.contains("function observeRims"))
        assertTrue(html.contains("id=\"coverBox\""))
        assertTrue(html.contains("id=\"cover\""))
        assertTrue(html.contains("id=\"seek\""))
        assertTrue(html.contains("id=\"volume\""))
        assertTrue(html.contains("id=\"night\""))
        assertTrue(html.contains("id=\"sleep\""))
        assertTrue(html.contains("id=\"send\""))
        assertTrue(html.contains("id=\"files\""))
        assertTrue(html.contains("id=\"q\""))
        assertTrue(html.contains("id=\"list\""))
        assertTrue(html.contains("id=\"toast\""))
    }

    @Test
    fun `remote html page has zero preview mock data and zero broken kotlin interpolation`() {
        val html = LocalHttpServer.HTML_REMOTE_PAGE
        // Ensure sample tracks and hardcoded preview storage string are completely removed
        assertFalse(html.contains("مشاري العفاسي"))
        assertFalse(html.contains("ماهر المعيقلي"))
        assertFalse(html.contains("فجرية بصوت الشيخ"))
        assertFalse(html.contains("'3.4 GB'"))
        assertFalse(html.contains("const S={play:false,shuf:false,rep:false,vol:63"))

        // Ensure JS template literals survived Kotlin raw string escaping intact
        assertTrue(html.contains("<svg class=\"i \${c}\"><use href=\"#i-\${n}\"/></svg>"))
        assertTrue(html.contains("المتاح: <bdi>\${esc(S.free)}</bdi>"))
        assertTrue(html.contains("data-id=\"\${esc(x.id)}\""))
    }

    @Test
    fun `remote html page wires all real tv endpoints and file management ui`() {
        val html = LocalHttpServer.HTML_REMOTE_PAGE
        assertTrue(html.contains("/api/status"))
        assertTrue(html.contains("/api/tracks"))
        assertTrue(html.contains("/api/artwork"))
        assertTrue(html.contains("/api/command"))
        assertTrue(html.contains("/api/cast_audio"))
        assertTrue(html.contains("/api/sync_time"))
        assertTrue(html.contains("عند نهاية السورة الحالية"))
        assertTrue(html.contains("d.sleepUntilEndOfTrack"))
        assertTrue(html.contains("id=\"modalBd\""))
        assertTrue(html.contains("data-more="))
        assertTrue(html.contains("openRenameModal"))
        assertTrue(html.contains("openDeleteModal"))
        assertTrue(html.contains("rename_track"))
        assertTrue(html.contains("delete_track"))
        assertTrue(html.contains("id=\"toastTx\""))
    }

    @Test
    fun `artwork extractor detects png webp gif and jpeg mime types accurately`() {
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val webpHeader = "RIFF1234WEBP".toByteArray(Charsets.US_ASCII)
        val gifHeader = "GIF89a".toByteArray(Charsets.US_ASCII)

        assertEquals("image/png", ArtworkExtractor.detectImageMimeType(pngHeader))
        assertEquals("image/jpeg", ArtworkExtractor.detectImageMimeType(jpegHeader))
        assertEquals("image/webp", ArtworkExtractor.detectImageMimeType(webpHeader))
        assertEquals("image/gif", ArtworkExtractor.detectImageMimeType(gifHeader))
    }
}
