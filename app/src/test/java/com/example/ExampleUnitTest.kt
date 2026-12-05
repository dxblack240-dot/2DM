package com.example

import com.example.data.model.MediaCategory
import com.example.data.network.LinkAnalyzer
import com.example.ui.i18n.EnglishStrings
import com.example.ui.i18n.IndonesianStrings
import com.example.ui.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `link analyzer categorizes media types accurately`() {
        assertEquals(MediaCategory.VIDEO, LinkAnalyzer.categorize("video/mp4", "clip.mp4"))
        assertEquals(MediaCategory.AUDIO, LinkAnalyzer.categorize("audio/mpeg", "song.mp3"))
        assertEquals(MediaCategory.DOCUMENT, LinkAnalyzer.categorize("application/pdf", "guide.pdf"))
        assertEquals(MediaCategory.IMAGE, LinkAnalyzer.categorize("image/png", "cover.png"))
        assertEquals(MediaCategory.ARCHIVE, LinkAnalyzer.categorize("application/zip", "pack.zip"))
    }

    @Test
    fun `link analyzer guesses mime types from extensions`() {
        assertEquals("video/mp4", LinkAnalyzer.guessMimeFromExtension("mp4"))
        assertEquals("audio/mpeg", LinkAnalyzer.guessMimeFromExtension("mp3"))
        assertEquals("audio/mp4", LinkAnalyzer.guessMimeFromExtension("m4a"))
        assertEquals("application/pdf", LinkAnalyzer.guessMimeFromExtension("pdf"))
    }

    @Test
    fun `formatters format bytes and duration`() {
        assertEquals("1.50 MB", Formatters.formatBytes(1572864L))
        assertEquals("01:05", Formatters.formatDuration(65_000L))
        assertEquals("15:00", Formatters.formatCountdown(900))
    }

    @Test
    fun `bilingual strings are populated for both languages`() {
        assertTrue(IndonesianStrings.brandTitle.isNotBlank())
        assertTrue(EnglishStrings.brandTitle.isNotBlank())
        assertEquals("Unduhan", IndonesianStrings.navDownloads)
        assertEquals("Downloads", EnglishStrings.navDownloads)
    }
}
