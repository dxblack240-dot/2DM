package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.MediaItemEntity
import com.example.data.model.MediaCategory
import com.example.data.model.SortOrder
import com.example.storage.ScopedStorageHelper
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.util.Formatters
import com.example.ui.viewmodel.LibraryViewModel

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    storageHelper: ScopedStorageHelper,
    onPlayMedia: (MediaItemEntity, List<MediaItemEntity>) -> Unit,
    onSendToConverter: (MediaItemEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val items by viewModel.filteredItems.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    var showSortMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<MediaItemEntity?>(null) }
    var playlistTarget by remember { mutableStateOf<MediaItemEntity?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var activePlaylistId by remember { mutableStateOf<Long?>(null) }

    val visualPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { viewModel.importUri(it) } }

    val docPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importUri(it) } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))

        // Search & Sort Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_search_input"),
                placeholder = { Text(strings.searchFiles, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )
            Box {
                IconButton(
                    onClick = { showSortMenu = true },
                    modifier = Modifier.testTag("library_sort_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = strings.sortNewest)
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(strings.sortNewest) },
                        onClick = {
                            viewModel.setSortOrder(SortOrder.DATE_DESC)
                            showSortMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.sortName) },
                        onClick = {
                            viewModel.setSortOrder(SortOrder.NAME_ASC)
                            showSortMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.sortSize) },
                        onClick = {
                            viewModel.setSortOrder(SortOrder.SIZE_DESC)
                            showSortMenu = false
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Import Buttons & Playlist strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    visualPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_media_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.importFromDevice, maxLines = 1)
            }
            OutlinedButton(
                onClick = { docPicker.launch(arrayOf("audio/*", "application/pdf", "*/*")) },
                modifier = Modifier.testTag("import_audio_doc_button")
            ) {
                Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Audio / PDF", maxLines = 1)
            }
            IconButton(
                onClick = { showCreatePlaylistDialog = true },
                modifier = Modifier.testTag("create_playlist_button")
            ) {
                Icon(Icons.Default.QueueMusic, contentDescription = strings.createPlaylist)
            }
        }

        if (playlists.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = activePlaylistId == null,
                        onClick = { activePlaylistId = null },
                        label = { Text(strings.catAll) }
                    )
                }
                items(playlists, key = { it.id }) { pl ->
                    FilterChip(
                        selected = activePlaylistId == pl.id,
                        onClick = {
                            activePlaylistId = if (activePlaylistId == pl.id) null else pl.id
                        },
                        label = { Text(pl.name) }
                    )
                }
            }
        }

        // Categories
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cats = listOf(
                MediaCategory.ALL to strings.catAll,
                MediaCategory.VIDEO to strings.catVideo,
                MediaCategory.AUDIO to strings.catAudio,
                MediaCategory.DOCUMENT to strings.catDocument,
                MediaCategory.IMAGE to strings.catImage,
                MediaCategory.ARCHIVE to strings.catArchive
            )
            items(cats) { (cat, label) ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { viewModel.selectCategory(cat) },
                    label = { Text(label) },
                    modifier = Modifier.testTag("cat_${cat.name}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        val activePlaylistItems by if (activePlaylistId != null) {
            viewModel.observePlaylistItems(activePlaylistId!!).collectAsStateWithLifecycle(emptyList())
        } else {
            remember { mutableStateOf(emptyList()) }
        }
        val displayList = if (activePlaylistId != null) activePlaylistItems else items

        if (displayList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(strings.emptyLibraryTitle, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        strings.emptyLibraryDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 84.dp)
            ) {
                items(displayList, key = { it.id }) { item ->
                    LibraryItemCard(
                        item = item,
                        onPlay = { onPlayMedia(item, displayList) },
                        onRename = { renameTarget = item },
                        onDelete = { viewModel.deleteItem(item) },
                        onShare = {
                            val shareIntent = storageHelper.createShareIntent(
                                item.contentUri,
                                item.filePath,
                                item.mimeType,
                                item.title
                            )
                            context.startActivity(Intent.createChooser(shareIntent, strings.share))
                        },
                        onMoveToVault = { viewModel.moveToVault(item) },
                        onConvert = { onSendToConverter(item) },
                        onAddToPlaylist = { playlistTarget = item }
                    )
                }
            }
        }
    }

    renameTarget?.let { target ->
        var newName by remember(target) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(strings.rename) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renameItem(target, newName)
                    renameTarget = null
                }) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(strings.cancel) }
            }
        )
    }

    if (showCreatePlaylistDialog) {
        var plName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text(strings.createPlaylist) },
            text = {
                OutlinedTextField(
                    value = plName,
                    onValueChange = { plName = it },
                    placeholder = { Text(strings.playlistNameHint) },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createPlaylist(plName)
                    showCreatePlaylistDialog = false
                }) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) { Text(strings.cancel) }
            }
        )
    }

    playlistTarget?.let { media ->
        AlertDialog(
            onDismissRequest = { playlistTarget = null },
            title = { Text(strings.addToPlaylist) },
            text = {
                Column {
                    if (playlists.isEmpty()) {
                        Text(strings.playlistNameHint)
                    } else {
                        playlists.forEach { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.addToPlaylist(pl.id, media.id)
                                        playlistTarget = null
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.QueueMusic, contentDescription = null)
                                Spacer(Modifier.width(10.dp))
                                Text(pl.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    playlistTarget = null
                    showCreatePlaylistDialog = true
                }) { Text(strings.createPlaylist) }
            },
            dismissButton = {
                TextButton(onClick = { playlistTarget = null }) { Text(strings.cancel) }
            }
        )
    }
}

@Composable
private fun LibraryItemCard(
    item: MediaItemEntity,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onMoveToVault: () -> Unit,
    onConvert: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    val strings = LocalAppStrings.current
    var showMenu by remember { mutableStateOf(false) }

    val icon = when (item.category) {
        MediaCategory.VIDEO -> Icons.Default.VideoFile
        MediaCategory.AUDIO -> Icons.Default.AudioFile
        MediaCategory.IMAGE -> Icons.Default.Image
        MediaCategory.DOCUMENT -> Icons.Default.PictureAsPdf
        MediaCategory.ARCHIVE -> Icons.Default.FolderZip
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlay() }
            .testTag("library_item_${item.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${Formatters.formatBytes(item.sizeBytes)} • ${item.category.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.category == MediaCategory.VIDEO || item.category == MediaCategory.AUDIO) {
                IconButton(onClick = onPlay, modifier = Modifier.testTag("play_item_${item.id}")) {
                    Icon(Icons.Default.PlayArrow, contentDescription = strings.open)
                }
            }
            Box {
                IconButton(onClick = { showMenu = true }, modifier = Modifier.testTag("menu_item_${item.id}")) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(strings.rename) },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                        onClick = { showMenu = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.share) },
                        leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = { showMenu = false; onShare() }
                    )
                    if (item.category == MediaCategory.VIDEO) {
                        DropdownMenuItem(
                            text = { Text(strings.convertToAudio) },
                            leadingIcon = { Icon(Icons.Default.MusicNote, null) },
                            onClick = { showMenu = false; onConvert() }
                        )
                    }
                    if (item.category == MediaCategory.VIDEO || item.category == MediaCategory.AUDIO) {
                        DropdownMenuItem(
                            text = { Text(strings.addToPlaylist) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                            onClick = { showMenu = false; onAddToPlaylist() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(strings.moveToVault) },
                        leadingIcon = { Icon(Icons.Default.Lock, null) },
                        onClick = { showMenu = false; onMoveToVault() }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.delete) },
                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { showMenu = false; onDelete() }
                    )
                }
            }
        }
    }
}
