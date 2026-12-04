package com.example

import com.example.data.AudioTrack
import com.example.data.QuranMediaSaver
import com.example.data.ReciterCategorizer
import com.example.data.RepeatMode
import com.example.player.LocalHttpServer
import com.example.viewmodel.AppNotice
import com.example.viewmodel.NoticeType
import com.example.viewmodel.QuranPlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceAndResumeTest {

    @Test
    fun `audio track formatting produces valid duration and size strings`() {
        assertEquals("00:00", AudioTrack.formatDuration(0L))
        assertEquals("02:05", AudioTrack.formatDuration(125_000L))
        assertEquals("01:01:05", AudioTrack.formatDuration(3_665_000L))
        assertEquals("1.5 MB", AudioTrack.formatSizeBytes(1_572_864L))
        assertEquals("", AudioTrack.formatSizeBytes(0L))
    }

    @Test
    fun `local http server parses end-of-surah and timed sleep timer params accurately`() {
        assertEquals(-1, LocalHttpServer.parseTimerMinutesParam("end"))
        assertEquals(-1, LocalHttpServer.parseTimerMinutesParam("-1"))
        assertEquals(15, LocalHttpServer.parseTimerMinutesParam("15"))
        assertEquals(60, LocalHttpServer.parseTimerMinutesParam(" 60 "))
        assertNull(LocalHttpServer.parseTimerMinutesParam("null"))
        assertNull(LocalHttpServer.parseTimerMinutesParam("off"))
        assertNull(LocalHttpServer.parseTimerMinutesParam("0"))
        assertNull(LocalHttpServer.parseTimerMinutesParam(""))
        assertNull(LocalHttpServer.parseTimerMinutesParam(null))
    }

    @Test
    fun `rename filename builder combines reciter and surah cleanly while keeping extension`() {
        assertEquals(
            "ماهر المعيقلي - سورة الكهف.mp3",
            QuranMediaSaver.buildRenamedFileName("018.mp3", "سورة الكهف", "ماهر المعيقلي")
        )
        assertEquals(
            "سورة الرحمن.m4a",
            QuranMediaSaver.buildRenamedFileName("old_track.m4a", "سورة الرحمن", null)
        )
        assertEquals(
            "الحصري - الفاتحة.flac",
            QuranMediaSaver.buildRenamedFileName("001.flac", "الفاتحة?", "الحصري")
        )
    }

    @Test
    fun `ui state supports topNotice, lastModifiedMs, and sleepUntilEndOfTrack`() {
        val track = AudioTrack(
            id = "file_1",
            title = "سورة الكهف",
            surahNameArabic = "سورة الكهف",
            reciterOrSubtitle = "مشاري العفاسي • MP3",
            fileName = "مشاري العفاسي - سورة الكهف.mp3",
            filePath = "/Download/Quran TV/مشاري العفاسي - سورة الكهف.mp3",
            uri = null,
            durationMs = 1_800_000L,
            sizeBytes = 24_000_000L,
            lastModifiedMs = 1_765_000_000_000L,
            reciterName = "مشاري العفاسي"
        )
        val notice = AppNotice(id = 1L, message = "تم التعديل: سورة الكهف", type = NoticeType.RENAME)
        val state = QuranPlayerUiState(
            tracks = listOf(track),
            currentTrack = track,
            repeatMode = RepeatMode.ONE,
            sleepUntilEndOfTrack = true,
            topNotice = notice
        )

        assertTrue(state.sleepUntilEndOfTrack)
        assertNull(state.sleepTimerMinutes)
        assertEquals(1_765_000_000_000L, state.currentTrack?.lastModifiedMs)
        assertEquals(NoticeType.RENAME, state.topNotice?.type)

        val categories = ReciterCategorizer.categorize(listOf(track))
        assertFalse(categories.isEmpty())
    }
}
