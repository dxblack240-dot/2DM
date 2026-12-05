package com.example.ui.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.AppContainer
import com.example.data.model.MediaCategory
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.ConverterScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.viewmodel.BrowserViewModel
import com.example.ui.viewmodel.ConverterViewModel
import com.example.ui.viewmodel.DownloadsViewModel
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.LombangViewModelFactory
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.serialization.Serializable

@Serializable object DownloadsRoute
@Serializable object LibraryRoute
@Serializable object BrowserRoute
@Serializable object ConverterRoute
@Serializable object VaultRoute
@Serializable object SettingsRoute
@Serializable object PlayerRoute

private data class NavTabItem(
    val route: Any,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LombangRoot(
    container: AppContainer,
    sharedUrl: String?,
    clipboardUrl: String?,
    isInPipMode: Boolean,
    onSharedUrlConsumed: () -> Unit,
    onClipboardUrlConsumed: () -> Unit,
    onEnterPip: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val navController = rememberNavController()
    val factory = remember(container) { LombangViewModelFactory(container) }

    val downloadsVm: DownloadsViewModel = viewModel(factory = factory)
    val libraryVm: LibraryViewModel = viewModel(factory = factory)
    val browserVm: BrowserViewModel = viewModel(factory = factory)
    val converterVm: ConverterViewModel = viewModel(factory = factory)
    val vaultVm: VaultViewModel = viewModel(factory = factory)
    val settingsVm: SettingsViewModel = viewModel(factory = factory)

    val playerState by container.playerManager.state.collectAsStateWithLifecycle()
    var browserExternalUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(sharedUrl) {
        if (!sharedUrl.isNullOrBlank()) {
            downloadsVm.inspectUrl(sharedUrl)
            navController.navigate(DownloadsRoute) { launchSingleTop = true }
            onSharedUrlConsumed()
        }
    }

    LaunchedEffect(clipboardUrl) {
        if (!clipboardUrl.isNullOrBlank()) {
            downloadsVm.offerClipboardUrl(clipboardUrl)
            onClipboardUrlConsumed()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isPlayerRoute = currentDestination?.hasRoute<PlayerRoute>() == true

    val tabs = listOf(
        NavTabItem(DownloadsRoute, strings.navDownloads, Icons.Default.Download, "nav_downloads"),
        NavTabItem(LibraryRoute, strings.navLibrary, Icons.Default.Folder, "nav_library"),
        NavTabItem(BrowserRoute, strings.navBrowser, Icons.Default.Language, "nav_browser"),
        NavTabItem(ConverterRoute, strings.navConverter, Icons.Default.AudioFile, "nav_converter"),
        NavTabItem(VaultRoute, strings.navVault, Icons.Default.Lock, "nav_vault")
    )

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    if (isInPipMode) {
        PlayerScreen(
            playerManager = container.playerManager,
            isInPipMode = true,
            onEnterPip = onEnterPip,
            onBack = { navController.popBackStack() }
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail && !isPlayerRoute) {
                NavigationRail(modifier = Modifier.padding(top = 8.dp)) {
                    tabs.forEach { tab ->
                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, maxLines = 1) },
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    if (!isPlayerRoute) {
                        CenterAlignedTopAppBar(
                            title = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = strings.brandTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = strings.brandSubtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { navController.navigate(SettingsRoute) { launchSingleTop = true } },
                                    modifier = Modifier.testTag("top_settings_button")
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = strings.settingsTitle)
                                }
                            }
                        )
                    }
                },
                bottomBar = {
                    if (!isPlayerRoute) {
                        Column(modifier = Modifier.navigationBarsPadding()) {
                            // Mini-player bar when media is active
                            playerState.currentItem?.let { currentMedia ->
                                Surface(
                                    tonalElevation = 6.dp,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            navController.navigate(PlayerRoute) { launchSingleTop = true }
                                        }
                                        .testTag("mini_player_bar")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Default.AudioFile,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = currentMedia.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { container.playerManager.togglePlayPause() },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(
                                                if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = "Play/Pause"
                                            )
                                        }
                                    }
                                }
                            }

                            if (!useRail) {
                                NavigationBar {
                                    tabs.forEach { tab ->
                                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { navigateTopLevel(tab.route) },
                                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                                            label = { Text(tab.label, maxLines = 1) },
                                            modifier = Modifier.testTag(tab.testTag)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = DownloadsRoute,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    composable<DownloadsRoute> {
                        DownloadsScreen(
                            viewModel = downloadsVm,
                            onOpenInBrowser = { url ->
                                browserExternalUrl = url
                                navigateTopLevel(BrowserRoute)
                            }
                        )
                    }
                    composable<LibraryRoute> {
                        LibraryScreen(
                            viewModel = libraryVm,
                            storageHelper = container.storageHelper,
                            onPlayMedia = { item, queue ->
                                if (item.category == MediaCategory.VIDEO || item.category == MediaCategory.AUDIO) {
                                    val playable = queue.filter {
                                        it.category == MediaCategory.VIDEO || it.category == MediaCategory.AUDIO
                                    }
                                    container.playerManager.playSingle(item, playable)
                                    navController.navigate(PlayerRoute) { launchSingleTop = true }
                                } else {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(Uri.parse(item.contentUri), item.mimeType)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(intent)
                                    }
                                }
                            },
                            onSendToConverter = { item ->
                                converterVm.selectSource(Uri.parse(item.contentUri), item.fileName)
                                navigateTopLevel(ConverterRoute)
                            }
                        )
                    }
                    composable<BrowserRoute> {
                        BrowserScreen(
                            viewModel = browserVm,
                            externalUrlRequest = browserExternalUrl,
                            onExternalUrlConsumed = { browserExternalUrl = null },
                            onSendLinkToDownloader = { url ->
                                downloadsVm.inspectUrl(url)
                                navigateTopLevel(DownloadsRoute)
                            }
                        )
                    }
                    composable<ConverterRoute> {
                        ConverterScreen(
                            viewModel = converterVm,
                            onPlayConverted = { item ->
                                container.playerManager.playSingle(item)
                                navController.navigate(PlayerRoute) { launchSingleTop = true }
                            }
                        )
                    }
                    composable<VaultRoute> {
                        VaultScreen(
                            viewModel = vaultVm,
                            cryptoManager = container.cryptoManager
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsScreen(viewModel = settingsVm)
                    }
                    composable<PlayerRoute> {
                        PlayerScreen(
                            playerManager = container.playerManager,
                            isInPipMode = false,
                            onEnterPip = onEnterPip,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
