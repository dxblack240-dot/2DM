package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.AppContainer
import com.example.data.local.BookmarkEntity
import com.example.data.local.DownloadEntity
import com.example.data.local.HistoryEntity
import com.example.data.local.MediaItemEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.VaultFileEntity
import com.example.data.model.AudioConvertFormat
import com.example.data.model.DetectedWebMedia
import com.example.data.model.LinkInspectResult
import com.example.data.model.MediaCategory
import com.example.data.model.MediaVariant
import com.example.data.model.SortOrder
import com.example.data.model.ThemeMode
import com.example.data.preferences.UserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class DownloadsUiState(
    val urlInput: String = "",
    val isInspecting: Boolean = false,
    val inspectResult: LinkInspectResult? = null,
    val inspectError: String? = null,
    val clipboardCandidate: String? = null
)

class DownloadsViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.downloadRepository
    private val prefs = container.preferences

    val downloads: StateFlow<List<DownloadEntity>> = repo.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _uiState = MutableStateFlow(DownloadsUiState())
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    fun setUrlInput(value: String) {
        _uiState.update { it.copy(urlInput = value, inspectError = null) }
    }

    fun offerClipboardUrl(url: String) {
        _uiState.update { it.copy(clipboardCandidate = url) }
    }

    fun dismissClipboardBanner() {
        _uiState.update { it.copy(clipboardCandidate = null) }
    }

    fun inspectUrl(rawUrl: String = _uiState.value.urlInput) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        _uiState.update {
            it.copy(
                urlInput = trimmed,
                isInspecting = true,
                inspectError = null,
                inspectResult = null,
                clipboardCandidate = null
            )
        }
        viewModelScope.launch {
            val result = repo.inspectUrl(trimmed)
            result.onSuccess { inspected ->
                _uiState.update { it.copy(isInspecting = false, inspectResult = inspected) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isInspecting = false,
                        inspectError = err.message ?: "Failed to inspect URL"
                    )
                }
            }
        }
    }

    fun dismissInspectSheet() {
        _uiState.update { it.copy(inspectResult = null) }
    }

    fun startDownload(
        variant: MediaVariant,
        connections: Int,
        wifiOnly: Boolean,
        delayMinutes: Long
    ) {
        viewModelScope.launch {
            repo.enqueueDownload(
                url = variant.url,
                fileName = variant.fileName,
                mimeType = variant.mimeType,
                totalBytes = variant.sizeBytes,
                connections = connections,
                wifiOnly = wifiOnly,
                delayMinutes = delayMinutes
            )
            _uiState.update { it.copy(inspectResult = null, urlInput = "") }
        }
    }

    fun quickStartDirectUrl(url: String, title: String, mimeType: String) {
        viewModelScope.launch {
            val s = prefs.settingsFlow.first()
            val fileName = com.example.data.network.LinkAnalyzer.deriveFileName(url, mimeType)
            repo.enqueueDownload(
                url = url,
                fileName = if (title.isNotBlank() && !title.contains('/')) {
                    val ext = fileName.substringAfterLast('.', "mp4")
                    "${title.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.$ext"
                } else fileName,
                mimeType = mimeType,
                totalBytes = -1L,
                connections = s.defaultConnections,
                wifiOnly = s.wifiOnlyDefault
            )
        }
    }

    fun pause(id: Long) = viewModelScope.launch { repo.pauseDownload(id) }
    fun resume(id: Long) = viewModelScope.launch { repo.resumeDownload(id) }
    fun retry(id: Long) = viewModelScope.launch { repo.retryDownload(id) }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteDownload(id) }
    fun clearCompleted() = viewModelScope.launch { repo.clearCompleted() }
}

class LibraryViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.libraryRepository
    private val vaultRepo = container.vaultRepository

    private val _selectedCategory = MutableStateFlow(MediaCategory.ALL)
    val selectedCategory: StateFlow<MediaCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOrder = MutableStateFlow(SortOrder.DATE_DESC)
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    val playlists: StateFlow<List<PlaylistEntity>> = repo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredItems: StateFlow<List<MediaItemEntity>> = combine(
        repo.libraryItems,
        _selectedCategory,
        _searchQuery,
        _sortOrder
    ) { items, cat, query, sort ->
        val byCat = if (cat == MediaCategory.ALL) items else items.filter { it.category == cat }
        val byQuery = if (query.isBlank()) byCat else byCat.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.fileName.contains(query, ignoreCase = true)
        }
        when (sort) {
            SortOrder.DATE_DESC -> byQuery.sortedByDescending { it.addedAt }
            SortOrder.NAME_ASC -> byQuery.sortedBy { it.title.lowercase() }
            SortOrder.SIZE_DESC -> byQuery.sortedByDescending { it.sizeBytes }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectCategory(cat: MediaCategory) { _selectedCategory.value = cat }
    fun setSearchQuery(q: String) { _searchQuery.value = q }
    fun setSortOrder(order: SortOrder) { _sortOrder.value = order }

    fun importUri(uri: Uri) = viewModelScope.launch { repo.importDeviceUri(uri) }
    fun renameItem(item: MediaItemEntity, newTitle: String) =
        viewModelScope.launch { repo.renameItem(item, newTitle) }
    fun deleteItem(item: MediaItemEntity) = viewModelScope.launch { repo.deleteItem(item) }
    fun moveToVault(item: MediaItemEntity) = viewModelScope.launch { vaultRepo.moveLibraryItemToVault(item) }
    fun createPlaylist(name: String) = viewModelScope.launch {
        if (name.isNotBlank()) repo.createPlaylist(name)
    }
    fun addToPlaylist(playlistId: Long, itemId: Long) =
        viewModelScope.launch { repo.addToPlaylist(playlistId, itemId) }
    fun deletePlaylist(playlistId: Long) =
        viewModelScope.launch { repo.deletePlaylist(playlistId) }
    fun observePlaylistItems(playlistId: Long) = repo.observePlaylistItems(playlistId)
}

data class BrowserTab(
    val id: String,
    val title: String,
    val url: String,
    val isPrivate: Boolean = false
)

class BrowserViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.browserRepository
    private val prefs = container.preferences

    val bookmarks: StateFlow<List<BookmarkEntity>> = repo.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history: StateFlow<List<HistoryEntity>> = repo.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val settings: StateFlow<UserSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _tabs = MutableStateFlow(
        listOf(
            BrowserTab(
                id = "tab_1",
                title = "Internet Archive",
                url = "https://archive.org/details/movies",
                isPrivate = false
            )
        )
    )
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabIndex = MutableStateFlow(0)
    val activeTabIndex: StateFlow<Int> = _activeTabIndex.asStateFlow()

    private val _detectedMedia = MutableStateFlow<List<DetectedWebMedia>>(emptyList())
    val detectedMedia: StateFlow<List<DetectedWebMedia>> = _detectedMedia.asStateFlow()

    private val _blockedPopupCount = MutableStateFlow(0)
    val blockedPopupCount: StateFlow<Int> = _blockedPopupCount.asStateFlow()

    fun openNewTab(url: String = "https://commons.wikimedia.org", isPrivate: Boolean = false) {
        val newTab = BrowserTab(
            id = "tab_${System.currentTimeMillis()}",
            title = if (isPrivate) "Private Tab" else "Tab",
            url = url,
            isPrivate = isPrivate
        )
        _tabs.update { it + newTab }
        _activeTabIndex.value = _tabs.value.lastIndex
        _detectedMedia.value = emptyList()
    }

    fun selectTab(index: Int) {
        if (index in _tabs.value.indices) {
            _activeTabIndex.value = index
            _detectedMedia.value = emptyList()
        }
    }

    fun closeTab(index: Int) {
        if (_tabs.value.size <= 1) return
        _tabs.update { list -> list.filterIndexed { i, _ -> i != index } }
        _activeTabIndex.value = _activeTabIndex.value.coerceIn(0, _tabs.value.lastIndex)
    }

    fun togglePrivateForActiveTab() {
        val idx = _activeTabIndex.value
        _tabs.update { list ->
            list.mapIndexed { i, tab ->
                if (i == idx) tab.copy(isPrivate = !tab.isPrivate) else tab
            }
        }
    }

    fun updateActiveTabInfo(title: String, url: String) {
        val idx = _activeTabIndex.value
        val current = _tabs.value.getOrNull(idx) ?: return
        _tabs.update { list ->
            list.mapIndexed { i, tab ->
                if (i == idx) tab.copy(title = title.ifBlank { tab.title }, url = url) else tab
            }
        }
        if (!current.isPrivate && url.startsWith("http")) {
            viewModelScope.launch { repo.recordHistory(title, url) }
        }
    }

    fun addDetectedMedia(media: DetectedWebMedia) {
        _detectedMedia.update { list ->
            if (list.any { it.url == media.url }) list else (list + media).takeLast(15)
        }
    }

    fun clearDetectedMedia() {
        _detectedMedia.value = emptyList()
    }

    fun incrementBlockedPopup() {
        _blockedPopupCount.update { it + 1 }
    }

    fun togglePopupBlocker(enabled: Boolean) {
        viewModelScope.launch { prefs.setPopupBlockerEnabled(enabled) }
    }

    fun addBookmark(title: String, url: String) =
        viewModelScope.launch { repo.addBookmark(title, url) }

    fun deleteBookmark(id: Long) =
        viewModelScope.launch { repo.deleteBookmark(id) }

    fun clearHistory() =
        viewModelScope.launch { repo.clearHistory() }
}

data class ConverterUiState(
    val selectedUri: Uri? = null,
    val selectedTitle: String = "",
    val selectedFormat: AudioConvertFormat = AudioConvertFormat.MP3_192,
    val isConverting: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    val lastOutput: MediaItemEntity? = null
)

@UnstableApi
class ConverterViewModel(private val container: AppContainer) : ViewModel() {
    private val engine = container.converterEngine
    private val _uiState = MutableStateFlow(ConverterUiState())
    val uiState: StateFlow<ConverterUiState> = _uiState.asStateFlow()

    val libraryVideos: StateFlow<List<MediaItemEntity>> = container.libraryRepository.libraryItems
        .combine(MutableStateFlow(Unit)) { list, _ ->
            list.filter { it.category == MediaCategory.VIDEO }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectSource(uri: Uri, title: String) {
        _uiState.update {
            it.copy(
                selectedUri = uri,
                selectedTitle = title,
                error = null,
                lastOutput = null,
                progress = 0f
            )
        }
    }

    fun selectFormat(format: AudioConvertFormat) {
        _uiState.update { it.copy(selectedFormat = format) }
    }

    fun convert() {
        val current = _uiState.value
        val uri = current.selectedUri ?: return
        _uiState.update { it.copy(isConverting = true, progress = 0.02f, error = null, lastOutput = null) }
        viewModelScope.launch {
            val result = engine.convertVideoToAudio(
                sourceUri = uri,
                baseName = current.selectedTitle,
                format = current.selectedFormat,
                onProgress = { p -> _uiState.update { it.copy(progress = p) } }
            )
            result.onSuccess { item ->
                _uiState.update {
                    it.copy(isConverting = false, progress = 1f, lastOutput = item)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isConverting = false,
                        progress = 0f,
                        error = err.message ?: "Conversion failed"
                    )
                }
            }
        }
    }
}

data class VaultUiState(
    val isUnlocked: Boolean = false,
    val pinError: Boolean = false,
    val previewFile: File? = null,
    val isBusy: Boolean = false
)

class VaultViewModel(private val container: AppContainer) : ViewModel() {
    private val prefs = container.preferences
    private val crypto = container.cryptoManager
    private val repo = container.vaultRepository

    val settings: StateFlow<UserSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())
    val vaultFiles: StateFlow<List<VaultFileEntity>> = repo.vaultFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val libraryItems: StateFlow<List<MediaItemEntity>> = container.libraryRepository.libraryItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(VaultUiState())
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    fun isBiometricAvailable(): Boolean = crypto.isBiometricAvailable()

    fun setupPin(pin: String) {
        viewModelScope.launch {
            val salt = crypto.generateSalt()
            val hash = crypto.hashPin(pin, salt)
            prefs.setVaultPin(hash, salt)
            _uiState.update { it.copy(isUnlocked = true, pinError = false) }
        }
    }

    fun verifyPin(pin: String) {
        viewModelScope.launch {
            val s = prefs.settingsFlow.first()
            if (crypto.verifyPin(pin, s.vaultPinHash, s.vaultPinSalt)) {
                _uiState.update { it.copy(isUnlocked = true, pinError = false) }
            } else {
                _uiState.update { it.copy(pinError = true) }
            }
        }
    }

    fun unlockViaBiometric() {
        _uiState.update { it.copy(isUnlocked = true, pinError = false) }
    }

    fun lockVault() {
        _uiState.value.previewFile?.delete()
        _uiState.update { VaultUiState(isUnlocked = false) }
    }

    fun importUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            repo.importUriToVault(uri)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun moveLibraryItemToVault(item: MediaItemEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            repo.moveLibraryItemToVault(item)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun exportToLibrary(file: VaultFileEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            repo.exportFromVaultToLibrary(file)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun decryptForPlay(file: VaultFileEntity, onReady: (File) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val temp = repo.decryptForPreview(file)
            _uiState.update { it.copy(isBusy = false, previewFile = temp) }
            onReady(temp)
        }
    }

    fun deleteFile(file: VaultFileEntity) {
        viewModelScope.launch { repo.deleteVaultFile(file) }
    }
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val prefs = container.preferences

    val settings: StateFlow<UserSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefs.setThemeMode(mode) }
    fun setLanguage(code: String) = viewModelScope.launch { prefs.setLanguage(code) }
    fun setSaveFolder(uri: String?, label: String) = viewModelScope.launch { prefs.setSaveFolder(uri, label) }
    fun setDefaultConnections(count: Int) = viewModelScope.launch { prefs.setDefaultConnections(count) }
    fun setMaxParallelDownloads(count: Int) = viewModelScope.launch { prefs.setMaxParallelDownloads(count) }
    fun setWifiOnlyDefault(enabled: Boolean) = viewModelScope.launch { prefs.setWifiOnlyDefault(enabled) }
    fun setAutoRetry(enabled: Boolean) = viewModelScope.launch { prefs.setAutoRetryEnabled(enabled) }
    fun setBiometric(enabled: Boolean) = viewModelScope.launch { prefs.setBiometricEnabled(enabled) }
}

@UnstableApi
class LombangViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(DownloadsViewModel::class.java) -> DownloadsViewModel(container) as T
            modelClass.isAssignableFrom(LibraryViewModel::class.java) -> LibraryViewModel(container) as T
            modelClass.isAssignableFrom(BrowserViewModel::class.java) -> BrowserViewModel(container) as T
            modelClass.isAssignableFrom(ConverterViewModel::class.java) -> ConverterViewModel(container) as T
            modelClass.isAssignableFrom(VaultViewModel::class.java) -> VaultViewModel(container) as T
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container) as T
            else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
        }
    }
}
