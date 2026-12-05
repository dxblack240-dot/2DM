package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.DetectedWebMedia
import com.example.data.network.LinkAnalyzer
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.viewmodel.BrowserViewModel

private val MEDIA_EXTENSIONS = listOf(".mp4", ".m4a", ".mp3", ".webm", ".mkv", ".ogg", ".pdf", ".zip")

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    externalUrlRequest: String?,
    onExternalUrlConsumed: () -> Unit,
    onSendLinkToDownloader: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    val activeIdx by viewModel.activeTabIndex.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val detectedMedia by viewModel.detectedMedia.collectAsStateWithLifecycle()
    val blockedCount by viewModel.blockedPopupCount.collectAsStateWithLifecycle()

    val activeTab = tabs.getOrNull(activeIdx)
    var addressText by remember(activeTab?.id, activeTab?.url) {
        mutableStateOf(activeTab?.url ?: "https://archive.org")
    }
    var pageProgress by remember { mutableIntStateOf(100) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showDetectedSheet by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(externalUrlRequest) {
        if (!externalUrlRequest.isNullOrBlank()) {
            viewModel.openNewTab(externalUrlRequest, isPrivate = false)
            onExternalUrlConsumed()
        }
    }

    val isBookmarked = bookmarks.any { it.url == activeTab?.url }

    Column(modifier = modifier.fillMaxSize()) {
        // Tab strip
        Surface(tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(tabs) { idx, tab ->
                        FilterChip(
                            selected = idx == activeIdx,
                            onClick = { viewModel.selectTab(idx) },
                            label = {
                                Text(
                                    text = (if (tab.isPrivate) "🕶 " else "") + tab.title.take(14),
                                    maxLines = 1
                                )
                            },
                            trailingIcon = if (tabs.size > 1) {
                                {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Close tab",
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { viewModel.closeTab(idx) }
                                    )
                                }
                            } else null
                        )
                    }
                }
                IconButton(
                    onClick = { viewModel.openNewTab() },
                    modifier = Modifier.testTag("new_tab_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = strings.newTab)
                }
            }
        }

        // Address bar + controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { webViewRef?.goBack() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            OutlinedTextField(
                value = addressText,
                onValueChange = { addressText = it },
                modifier = Modifier
                    .weight(1f)
                    .testTag("browser_address_input"),
                placeholder = { Text(strings.addressHint) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = {
                        val dest = normalizeBrowserInput(addressText)
                        webViewRef?.loadUrl(dest)
                    }
                )
            )
            IconButton(
                onClick = {
                    val url = activeTab?.url ?: addressText
                    if (!isBookmarked) {
                        viewModel.addBookmark(activeTab?.title ?: url, url)
                    }
                },
                modifier = Modifier.testTag("bookmark_toggle_button")
            ) {
                Icon(
                    if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = strings.bookmarks,
                    tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(Icons.Default.Refresh, contentDescription = "Reload")
            }
        }

        // Quick action bar: Private mode, Popup blocker, Bookmarks, History
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = activeTab?.isPrivate == true,
                onClick = {
                    viewModel.togglePrivateForActiveTab()
                    CookieManager.getInstance().setAcceptCookie(activeTab?.isPrivate == true)
                },
                leadingIcon = { Icon(Icons.Default.PrivacyTip, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(strings.privateMode, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("private_mode_chip")
            )
            FilterChip(
                selected = settings.popupBlockerEnabled,
                onClick = { viewModel.togglePopupBlocker(!settings.popupBlockerEnabled) },
                leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("${strings.popupBlocker} ($blockedCount)", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("popup_blocker_chip")
            )
            Row {
                IconButton(onClick = { showBookmarksSheet = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Bookmark, contentDescription = strings.bookmarks, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { showHistorySheet = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.History, contentDescription = strings.history, modifier = Modifier.size(20.dp))
                }
            }
        }

        if (pageProgress < 100) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // WebView + Detected Media FAB
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val currentTabUrl = activeTab?.url ?: "https://archive.org"
            val isPrivate = activeTab?.isPrivate == true
            val popupBlock = settings.popupBlockerEnabled

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        this.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = !isPrivate
                            databaseEnabled = !isPrivate
                            mediaPlaybackRequiresUserGesture = false
                            cacheMode = if (isPrivate) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                            setSupportMultipleWindows(true)
                            javaScriptCanOpenWindowsAutomatically = !popupBlock
                        }
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onMediaFound(url: String, mime: String, title: String) {
                                    if (url.startsWith("http")) {
                                        viewModel.addDetectedMedia(
                                            DetectedWebMedia(
                                                url = url,
                                                title = title.ifBlank { LinkAnalyzer.deriveFileName(url, mime) },
                                                mimeType = mime.ifBlank { "video/mp4" }
                                            )
                                        )
                                    }
                                }
                            },
                            "LombangSniffer"
                        )

                        setDownloadListener { dlUrl, _, _, mimeType, _ ->
                            viewModel.addDetectedMedia(
                                DetectedWebMedia(
                                    url = dlUrl,
                                    title = LinkAnalyzer.deriveFileName(dlUrl, mimeType),
                                    mimeType = mimeType
                                )
                            )
                            onSendLinkToDownloader(dlUrl)
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                pageProgress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                val u = view?.url ?: return
                                viewModel.updateActiveTabInfo(title.orEmpty(), u)
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?
                            ): Boolean {
                                if (settings.popupBlockerEnabled && (!isUserGesture || isDialog)) {
                                    viewModel.incrementBlockedPopup()
                                    return false
                                }
                                return super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    addressText = url
                                    viewModel.clearDetectedMedia()
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) {
                                    addressText = url
                                    viewModel.updateActiveTabInfo(view?.title.orEmpty(), url)
                                    injectMediaSnifferJs(view)
                                }
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                val lower = reqUrl.lowercase().substringBefore('?')
                                if (MEDIA_EXTENSIONS.any { lower.endsWith(it) }) {
                                    val ext = lower.substringAfterLast('.', "mp4")
                                    val mime = LinkAnalyzer.guessMimeFromExtension(ext)
                                    viewModel.addDetectedMedia(
                                        DetectedWebMedia(
                                            url = reqUrl,
                                            title = LinkAnalyzer.deriveFileName(reqUrl, mime),
                                            mimeType = mime
                                        )
                                    )
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                return true
                            }
                        }
                        loadUrl(currentTabUrl)
                        webViewRef = this
                    }
                },
                update = { wv ->
                    wv.settings.cacheMode = if (isPrivate) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                    wv.settings.domStorageEnabled = !isPrivate
                    wv.settings.javaScriptCanOpenWindowsAutomatically = !popupBlock
                    if (wv.url != currentTabUrl && currentTabUrl.startsWith("http")) {
                        // Only navigate when tab switched or external URL requested
                        if (wv.tag != activeTab?.id) {
                            wv.tag = activeTab?.id
                            wv.loadUrl(currentTabUrl)
                        }
                    }
                }
            )

            FloatingActionButton(
                onClick = { showDetectedSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 84.dp)
                    .testTag("detected_media_fab")
            ) {
                BadgedBox(
                    badge = {
                        if (detectedMedia.isNotEmpty()) {
                            Badge { Text(detectedMedia.size.toString()) }
                        }
                    }
                ) {
                    Icon(Icons.Default.Download, contentDescription = strings.detectedMedia)
                }
            }
        }
    }

    if (showDetectedSheet) {
        ModalBottomSheet(onDismissRequest = { showDetectedSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(strings.detectedMedia, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                if (detectedMedia.isEmpty()) {
                    Text(
                        strings.noDetectedMedia,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        showDetectedSheet = false
                        activeTab?.url?.let { onSendLinkToDownloader(it) }
                    }) {
                        Text(strings.analyzeBtn)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(detectedMedia) { media ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showDetectedSheet = false
                                        onSendLinkToDownloader(media.url)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null)
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(media.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            media.mimeType,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(strings.bookmarks, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(bookmarks, key = { it.id }) { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    webViewRef?.loadUrl(bm.url)
                                    showBookmarksSheet = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Bookmark, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bm.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bm.url, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            IconButton(onClick = { viewModel.deleteBookmark(bm.id) }) {
                                Icon(Icons.Default.Close, contentDescription = strings.delete)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.history, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { viewModel.clearHistory() }) {
                        Text(strings.clearHistory)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history, key = { it.id }) { hist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    webViewRef?.loadUrl(hist.url)
                                    showHistorySheet = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(hist.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(hist.url, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun normalizeBrowserInput(input: String): String {
    val trimmed = input.trim()
    return when {
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
        else -> "https://duckduckgo.com/?q=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"
    }
}

private fun injectMediaSnifferJs(webView: WebView?) {
    val js = """
        (function() {
            var els = document.querySelectorAll('video, audio, source');
            els.forEach(function(el) {
                var s = el.currentSrc || el.src;
                if (s && s.indexOf('http') === 0) {
                    LombangSniffer.onMediaFound(s, el.type || 'video/mp4', document.title || 'Web Media');
                }
            });
        })();
    """.trimIndent()
    webView?.evaluateJavascript(js, null)
}
