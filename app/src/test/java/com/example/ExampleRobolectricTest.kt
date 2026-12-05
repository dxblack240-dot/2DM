package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.MediaCategory
import com.example.data.network.LinkAnalyzer
import com.example.security.VaultCryptoManager
import com.example.ui.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app_name matches Lombang`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Lombang", appName)
    }

    @Test
    fun `link analyzer categorizes media types accurately`() {
        assertEquals(MediaCategory.VIDEO, LinkAnalyzer.categorize("video/mp4", "clip.mp4"))
        assertEquals(MediaCategory.AUDIO, LinkAnalyzer.categorize("audio/mpeg", "song.mp3"))
        assertEquals(MediaCategory.DOCUMENT, LinkAnalyzer.categorize("application/pdf", "guide.pdf"))
        assertEquals(MediaCategory.ARCHIVE, LinkAnalyzer.categorize("application/zip", "pack.zip"))
    }

    @Test
    fun `pin hashing and verification work securely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val crypto = VaultCryptoManager(context)
        val salt = crypto.generateSalt()
        val hash = crypto.hashPin("4829", salt)
        assertTrue(crypto.verifyPin("4829", hash, salt))
        assertFalse(crypto.verifyPin("0000", hash, salt))
    }

    @Test
    fun `formatters format bytes and duration`() {
        assertEquals("1.50 MB", Formatters.formatBytes(1572864L))
        assertEquals("01:05", Formatters.formatDuration(65_000L))
    }
}
