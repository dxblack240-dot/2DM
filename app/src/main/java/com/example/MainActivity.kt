package com.example

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.example.data.model.MediaCategory
import com.example.data.preferences.UserSettings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsForLanguage
import com.example.ui.navigation.LombangRoot
import com.example.ui.theme.LombangTheme

@UnstableApi
class MainActivity : FragmentActivity() {

    private var incomingSharedUrl by mutableStateOf<String?>(null)
    private var clipboardDetectedUrl by mutableStateOf<String?>(null)
    private var isInPipMode by mutableStateOf(false)
    private var lastHandledClipboardText: String? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val app = application as LombangApp
        val container = app.container

        setContent {
            val settings by container.preferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )
            val appStrings = stringsForLanguage(settings.languageCode)

            CompositionLocalProvider(LocalAppStrings provides appStrings) {
                LombangTheme(themeMode = settings.themeMode) {
                    LombangRoot(
                        container = container,
                        sharedUrl = incomingSharedUrl,
                        clipboardUrl = clipboardDetectedUrl,
                        isInPipMode = isInPipMode,
                        onSharedUrlConsumed = { incomingSharedUrl = null },
                        onClipboardUrlConsumed = { clipboardDetectedUrl = null },
                        onEnterPip = { enterPipIfSupported() }
                    )
                }
            }
        }
        window.decorView.post { requestNotificationPermissionIfNeeded() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        checkClipboardForLinks()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val app = application as LombangApp
        val current = app.container.playerManager.state.value
        if (current.isPlaying && current.currentItem?.category == MediaCategory.VIDEO) {
            enterPipIfSupported()
        } else {
            app.container.playerManager.onAppBackgrounded(isInPip = false)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            extractUrlFromText(sharedText)?.let { url ->
                incomingSharedUrl = url
            }
        }
    }

    private fun checkClipboardForLinks() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        if (text.isNotBlank() && text != lastHandledClipboardText) {
            extractUrlFromText(text)?.let { url ->
                lastHandledClipboardText = text
                clipboardDetectedUrl = url
            }
        }
    }

    private fun extractUrlFromText(text: String): String? {
        val match = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE).find(text)
        return match?.value
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
