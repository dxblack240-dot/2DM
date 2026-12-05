package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.media3.common.util.UnstableApi
import com.example.converter.MediaConverterEngine
import com.example.data.local.AppDatabase
import com.example.data.preferences.AppPreferences
import com.example.data.repository.BrowserRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.LibraryRepository
import com.example.data.repository.VaultRepository
import com.example.player.PlayerManager
import com.example.security.VaultCryptoManager
import com.example.storage.ScopedStorageHelper

@UnstableApi
class LombangApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        container = AppContainer(this)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val downloads = NotificationChannel(
                CHANNEL_DOWNLOADS,
                "Unduhan / Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            val playback = NotificationChannel(
                CHANNEL_PLAYBACK,
                "Pemutar Media / Media Player",
                NotificationManager.IMPORTANCE_LOW
            )
            val converter = NotificationChannel(
                CHANNEL_CONVERTER,
                "Konverter Audio / Audio Converter",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannels(listOf(downloads, playback, converter))
        }
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "lombang_downloads"
        const val CHANNEL_PLAYBACK = "lombang_playback"
        const val CHANNEL_CONVERTER = "lombang_converter"
    }
}

@UnstableApi
class AppContainer(app: Application) {
    val database = AppDatabase.getInstance(app)
    val preferences = AppPreferences(app)
    val storageHelper = ScopedStorageHelper(app)
    val cryptoManager = VaultCryptoManager(app)

    val downloadRepository = DownloadRepository(app, database.downloadDao(), preferences)
    val libraryRepository = LibraryRepository(
        app,
        database.mediaLibraryDao(),
        database.playlistDao(),
        storageHelper
    )
    val browserRepository = BrowserRepository(database.browserDao())
    val vaultRepository = VaultRepository(
        app,
        database.vaultDao(),
        database.mediaLibraryDao(),
        cryptoManager,
        storageHelper,
        preferences
    )
    val converterEngine = MediaConverterEngine(
        app,
        database.mediaLibraryDao(),
        storageHelper,
        preferences
    )
    val playerManager = PlayerManager(app)
}
