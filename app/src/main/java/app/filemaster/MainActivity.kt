package app.filemaster

import android.content.Intent
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Image as ImageIcon
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : ComponentActivity() {
    private var selectedTree by mutableStateOf<Uri?>(null)
    private var refreshKey by mutableIntStateOf(0)

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) { }
            selectedTree = uri
            getSharedPreferences("filemaster", MODE_PRIVATE).edit()
                .putString("selected_tree", uri.toString()).apply()
            refreshKey++
        }
    }

    override fun onResume() {
        super.onResume()
        refreshKey++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTree = getSharedPreferences("filemaster", MODE_PRIVATE)
            .getString("selected_tree", null)?.let(Uri::parse)
        setContent {
            var dark by remember {
                mutableStateOf(getSharedPreferences("filemaster", MODE_PRIVATE).getBoolean("dark_theme", true))
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                FileMasterScreen(
                    rootUri = selectedTree,
                    refreshKey = refreshKey,
                    onPickFolder = { folderPicker.launch(null) },
                    onRefresh = { refreshKey++ },
                    onToggleTheme = {
                        dark = !dark
                        getSharedPreferences("filemaster", MODE_PRIVATE).edit()
                            .putBoolean("dark_theme", dark).apply()
                    },
                    onOpenFile = { file ->
                        try {
                            val mime = contentResolver.getType(file.uri) ?: "*/*"
                            val shareUri = if (file.uri.scheme == "file") {
                                FileProvider.getUriForFile(this, "$packageName.fileprovider", File(file.uri.path ?: error("File path unavailable")))
                            } else file.uri
                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(shareUri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (_: Exception) { }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, UnstableApi::class)
@Composable
private fun FileMasterScreen(
    rootUri: Uri?,
    refreshKey: Int,
    onPickFolder: () -> Unit,
    onRefresh: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenFile: (DocumentFile) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showNewFolder by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf("Home") }
    var categoryEntries by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var dashboardSummary by remember { mutableStateOf<StorageSummary?>(null) }
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showCreatePdfDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("New file.txt") }
    var newFileContent by remember { mutableStateOf("") }
    var pdfFileName by remember { mutableStateOf("Document.pdf") }
    var pdfTitle by remember { mutableStateOf("") }
    var pdfBody by remember { mutableStateOf("") }
    var mediaQueue by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var mediaIndex by remember { mutableIntStateOf(0) }
    var mediaIsVideo by remember { mutableStateOf(false) }
    var showMediaPlayer by remember { mutableStateOf(false) }
    var previewFile by remember { mutableStateOf<DocumentFile?>(null) }
    var previewText by remember { mutableStateOf("") }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewIsText by remember { mutableStateOf(false) }
    var previewIsImage by remember { mutableStateOf(false) }
    var previewEditing by remember { mutableStateOf(false) }
    var imageEditing by remember { mutableStateOf(false) }
    var imageSaveAsName by remember { mutableStateOf("") }
    var showImageSaveAsDialog by remember { mutableStateOf(false) }
    var showImageResizeDialog by remember { mutableStateOf(false) }
    var resizeWidth by remember { mutableStateOf("") }
    var resizeHeight by remember { mutableStateOf("") }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var saveAsName by remember { mutableStateOf("") }
    var showRename by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showActionMenu by remember { mutableStateOf(false) }
    var infoFile by remember { mutableStateOf<DocumentFile?>(null) }
    var showZipDialog by remember { mutableStateOf(false) }
    var archiveName by remember { mutableStateOf("Archive") }
    var showStorageDialog by remember { mutableStateOf(false) }
    var storageSummary by remember { mutableStateOf<StorageSummary?>(null) }
    var folderName by remember { mutableStateOf("") }
    var renameValue by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var gridMode by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("Name") }
    var ascending by remember { mutableStateOf(true) }
    var recursiveSearch by remember { mutableStateOf(false) }
    var recursiveResults by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    val favorites = remember {
        mutableStateListOf<Uri>().apply {
            addAll(context.getSharedPreferences("filemaster", android.content.Context.MODE_PRIVATE)
                .getStringSet("favorites", emptySet()).orEmpty().mapNotNull { runCatching { Uri.parse(it) }.getOrNull() })
        }
    }
    var showFavorites by remember { mutableStateOf(false) }
    var showRecent by remember { mutableStateOf(false) }
    var clipboard by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var clipboardIsCut by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<Uri>() }
    val hasAllFilesAccess = remember(refreshKey) { Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager() }
    val rootFolder = remember(rootUri, hasAllFilesAccess) {
        if (hasAllFilesAccess) DocumentFile.fromFile(Environment.getExternalStorageDirectory())
        else rootUri?.let { DocumentFile.fromTreeUri(context, it) }
    }
    val folderStack = remember(rootFolder?.uri) { mutableStateListOf<DocumentFile>() }

    LaunchedEffect(rootFolder?.uri) {
        folderStack.clear()
        rootFolder?.let(folderStack::add)
        selected.clear()
        search = ""
        showFavorites = false
    }

    LaunchedEffect(rootUri, activeSection, refreshKey) {
        if (activeSection in setOf("Images", "Videos", "Music", "Documents")) {
            val root = rootFolder
            categoryEntries = if (root == null) emptyList() else withContext(Dispatchers.IO) {
                findCategoryDocuments(context, root, activeSection)
            }
        } else {
            categoryEntries = emptyList()
        }
    }
    LaunchedEffect(rootUri, refreshKey, activeSection) {
        if (activeSection == "Home") {
            val root = rootFolder
            dashboardSummary = if (root == null) null else withContext(Dispatchers.IO) {
                runCatching { calculateStorage(root) }.getOrNull()
            }
        }
    }

    val currentFolder = folderStack.lastOrNull()
    val trashFolder = remember(rootFolder?.uri, refreshKey) { rootFolder?.findFile(".FileMaster_Trash") }
    val isTrashFolder = currentFolder?.name == ".FileMaster_Trash"
    val allEntries = remember(currentFolder?.uri, refreshKey) {
        currentFolder?.listFiles()
            ?.filterNot { currentFolder.uri == folderStack.firstOrNull()?.uri && it.name == ".FileMaster_Trash" }
            ?.sortedWith(compareBy<DocumentFile> { !it.isDirectory }.thenBy { it.name.orEmpty().lowercase() })
            ?: emptyList()
    }
    val directSearchResults = remember(allEntries, search) {
        if (search.isBlank()) allEntries
        else allEntries.filter { it.name.orEmpty().contains(search.trim(), ignoreCase = true) }
    }
    LaunchedEffect(currentFolder?.uri, search, recursiveSearch, refreshKey) {
        if (search.isBlank() || !recursiveSearch || currentFolder == null) {
            recursiveResults = emptyList()
        } else {
            val folder = currentFolder
            val query = search.trim()
            recursiveResults = withContext(Dispatchers.IO) {
                searchDocuments(folder, query)
            }
        }
    }
    val favoriteEntries = remember(favorites.toList(), refreshKey) {
        favorites.mapNotNull { uri -> DocumentFile.fromSingleUri(context, uri) }
    }
    val recentEntries = remember(refreshKey, showRecent) {
        context.getSharedPreferences("filemaster", android.content.Context.MODE_PRIVATE)
            .getString("recent_files", "").orEmpty().lineSequence().filter { it.isNotBlank() }
            .mapNotNull { raw -> runCatching { DocumentFile.fromSingleUri(context, Uri.parse(raw)) }.getOrNull() }
            .filter { it.exists() }
            .toList()
    }
    val unsortedEntries = when {
        showRecent -> recentEntries.filter { search.isBlank() || it.name.orEmpty().contains(search, true) }
        showFavorites -> favoriteEntries
        activeSection in setOf("Images", "Videos", "Music", "Documents") -> categoryEntries.filter { search.isBlank() || it.name.orEmpty().contains(search, true) }
        search.isNotBlank() && recursiveSearch -> recursiveResults
        else -> directSearchResults
    }
    val visibleEntries = remember(unsortedEntries, sortMode, ascending) {
        val sorted = when (sortMode) {
            "Date" -> unsortedEntries.sortedBy { it.lastModified() }
            "Size" -> unsortedEntries.sortedBy { if (it.isDirectory) Long.MAX_VALUE else it.length() }
            "Type" -> unsortedEntries.sortedBy { if (it.isDirectory) "folder" else it.type.orEmpty() }
            else -> unsortedEntries.sortedBy { it.name.orEmpty().lowercase() }
        }
        if (ascending) sorted else sorted.asReversed()
    }
    val selectedFiles = (allEntries + categoryEntries + recursiveResults + favoriteEntries + recentEntries).distinctBy { it.uri }.filter { it.uri in selected }

    fun notify(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun openSection(section: String) {
        activeSection = section
        showFavorites = section == "Favorites"
        showRecent = section == "Recent"
        search = ""
        selected.clear()
        if (section == "Browse") {
            folderStack.clear()
            rootFolder?.let(folderStack::add)
        }
    }

    fun launchMedia(items: List<DocumentFile>, index: Int, video: Boolean) {
        if (items.isEmpty()) return
        mediaQueue = items
        mediaIndex = index.coerceIn(0, items.lastIndex)
        mediaIsVideo = video
        showMediaPlayer = true
    }

    fun openOrPreview(file: DocumentFile) {
        val mime = runCatching { context.contentResolver.getType(file.uri).orEmpty() }.getOrDefault("")
        val name = file.name.orEmpty()
        val extension = name.substringAfterLast(".", "").lowercase()
        val videoExtensions = setOf("mp4", "mkv", "webm", "3gp", "avi", "mov", "m4v", "ts")
        val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr")
        if (mime.startsWith("video/") || extension in videoExtensions) { launchMedia(listOf(file), 0, true); return }
        if (mime.startsWith("audio/") || extension in audioExtensions) { launchMedia(listOf(file), 0, false); return }
        val textExtensions = setOf("txt", "md", "json", "xml", "csv", "log", "kt", "java", "js", "css", "html", "htm", "py", "yaml", "yml", "ini", "properties")
        val isText = mime.startsWith("text/") || extension in textExtensions || mime in setOf("application/json", "application/xml")
        val isImage = mime.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        if (!isText && !isImage) { onOpenFile(file); return }
        previewFile = file
        previewText = ""
        previewBitmap = null
        previewIsText = isText
        previewIsImage = isImage
        previewEditing = false
        imageEditing = false
        previewError = null
        previewLoading = true
        scope.launch {
            try {
                if (isText) previewText = withContext(Dispatchers.IO) { readTextPreview(context, file) }
                else {
                    previewBitmap = withContext(Dispatchers.IO) { readImagePreview(context, file.uri) }
                    if (previewBitmap == null) previewError = "This image could not be displayed."
                }
            } catch (error: Exception) { previewError = error.message ?: "Preview could not be loaded." }
            finally { previewLoading = false }
        }
    }

    fun refresh() {
        selected.clear()
        onRefresh()
    }

    BackHandler(enabled = selected.isNotEmpty() || folderStack.size > 1 || activeSection != "Home") {
        if (selected.isNotEmpty()) selected.clear()
        else if (folderStack.size > 1) {
            folderStack.removeAt(folderStack.lastIndex)
            search = ""
        } else {
            activeSection = "Home"
            showFavorites = false
            showRecent = false
            search = ""
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(if (selected.isEmpty()) "FileMaster" else "${selected.size} selected") },
                navigationIcon = {
                    if (selected.isNotEmpty()) {
                        IconButton(onClick = { selected.clear(); showActionMenu = false }) { Icon(Icons.Default.ArrowBack, "Clear selection") }
                    } else if (folderStack.size > 1 || activeSection != "Home") {
                        IconButton(onClick = {
                            if (folderStack.size > 1) folderStack.removeAt(folderStack.lastIndex)
                            else { activeSection = "Home"; showFavorites = false; showRecent = false }
                            search = ""
                        }) { Icon(Icons.Default.ArrowBack, "Back") }
                    }
                },
                actions = {
                    if (selected.isNotEmpty()) {
                        // Selection actions live in the bottom three-dot menu, like ZArchiver.
                    } else if (activeSection == "Home") {
                        TextButton(onClick = onPickFolder) { Text("Change storage") }
                        TextButton(onClick = onToggleTheme) { Text("Theme") }
                    } else {
                        TextButton(onClick = {
                            showFavorites = !showFavorites
                            showRecent = false
                            selected.clear()
                            search = ""
                        }) { Text(if (showFavorites) "All files" else "Favorites") }
                        TextButton(onClick = {
                            showRecent = !showRecent
                            showFavorites = false
                            selected.clear()
                            search = ""
                        }) { Text(if (showRecent) "All files" else "Recent") }
                        IconButton(onClick = {
                            val trash = trashFolder
                            if (trash != null) {
                                folderStack.clear()
                                rootFolder?.let(folderStack::add)
                                folderStack.add(trash)
                                activeSection = "Browse"
                                showFavorites = false
                                showRecent = false
                                selected.clear()
                                search = ""
                            } else notify("Recycle Bin is empty")
                        }) { Icon(Icons.Default.RestoreFromTrash, "Recycle Bin") }
                        IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh") }
                        IconButton(onClick = { gridMode = !gridMode }) {
                            Icon(if (gridMode) Icons.Default.ViewList else Icons.Default.GridView, "Change view")
                        }
                        Box {
                            IconButton(onClick = { sortMenu = true }) {
                                Icon(Icons.Default.Sort, "Sort files")
                            }
                            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                listOf("Name", "Date", "Size", "Type").forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text(if (sortMode == mode) "✓ $mode" else mode) },
                                        onClick = { sortMode = mode; sortMenu = false }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (ascending) "Ascending" else "Descending") },
                                    onClick = { ascending = !ascending; sortMenu = false }
                                )
                            }
                        }
                        TextButton(onClick = {
                            val root = folderStack.firstOrNull()
                            if (root == null) {
                                notify("Choose a folder first")
                            } else {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { calculateStorage(root) }
                                    }
                                    result.onSuccess {
                                        storageSummary = it
                                        showStorageDialog = true
                                    }.onFailure {
                                        notify("Storage analysis failed; check folder access")
                                    }
                                }
                            }
                        }) { Text("Storage") }
                        TextButton(onClick = onToggleTheme) { Text("Theme") }
                    }
                }
            )
        },
        floatingActionButton = {
            if (rootFolder != null && activeSection != "Home") {
                Box {
                    FloatingActionButton(onClick = { showActionMenu = true }) {
                        Icon(
                            if (selected.isEmpty()) Icons.Default.Add else Icons.Default.MoreVert,
                            if (selected.isEmpty()) "Create" else "Selected file actions"
                        )
                    }
                    DropdownMenu(
                        expanded = showActionMenu,
                        onDismissRequest = { showActionMenu = false },
                        modifier = Modifier.widthIn(min = 224.dp)
                    ) {
                        if (selected.isNotEmpty()) {
                            val one = selectedFiles.singleOrNull()
                            if (one != null) {
                                DropdownMenuItem(
                                    text = { Text(if (one.isDirectory) "Open folder" else "Open") },
                                    onClick = {
                                        showActionMenu = false
                                        if (one.isDirectory) {
                                            folderStack.add(one)
                                            activeSection = "Browse"
                                            showFavorites = false
                                            showRecent = false
                                            search = ""
                                            selected.clear()
                                        } else {
                                            recordRecent(context, one)
                                            selected.clear()
                                            openOrPreview(one)
                                        }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Compress to *.zip") },
                                onClick = { showActionMenu = false; archiveName = "Archive"; showZipDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Compress to *.7z (Stage 6)") },
                                enabled = false,
                                onClick = {}
                            )
                            DropdownMenuItem(
                                text = { Text("Compress… (Stage 6)") },
                                enabled = false,
                                onClick = {}
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Copy") },
                                onClick = {
                                    clipboard = selectedFiles.toList()
                                    clipboardIsCut = false
                                    selected.clear()
                                    showActionMenu = false
                                    notify("Copied to clipboard")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Cut") },
                                onClick = {
                                    clipboard = selectedFiles.toList()
                                    clipboardIsCut = true
                                    selected.clear()
                                    showActionMenu = false
                                    notify("Ready to move")
                                }
                            )
                            if (one != null && one.name.orEmpty().endsWith(".zip", ignoreCase = true)) {
                                DropdownMenuItem(
                                    text = { Text("Extract here") },
                                    onClick = {
                                        showActionMenu = false
                                        val destination = currentFolder
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    extractZipArchive(one, destination ?: error("Choose a destination"), context)
                                                }
                                            }
                                            selected.clear()
                                            refresh()
                                            notify(if (result.isSuccess) "ZIP extracted" else "Extraction failed; check archive and storage")
                                        }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                onClick = { showActionMenu = false; showDeleteConfirm = true }
                            )
                            if (one != null) {
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    onClick = {
                                        renameValue = one.name.orEmpty()
                                        showActionMenu = false
                                        showRename = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Information") },
                                    onClick = { infoFile = one; showActionMenu = false }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Add to Favorites") },
                                onClick = {
                                    selectedFiles.filterNot { it.isDirectory }.forEach { if (it.uri !in favorites) favorites.add(it.uri) }
                                    context.getSharedPreferences("filemaster", android.content.Context.MODE_PRIVATE).edit()
                                        .putStringSet("favorites", favorites.map { it.toString() }.toSet()).apply()
                                    selected.clear()
                                    showActionMenu = false
                                    notify("Added to Favorites")
                                }
                            )
                            if (isTrashFolder) {
                                DropdownMenuItem(
                                    text = { Text("Restore") },
                                    onClick = {
                                        val targets = selectedFiles.toList()
                                        val destination = folderStack.firstOrNull()
                                        showActionMenu = false
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val root = destination ?: error("Root folder unavailable")
                                                    targets.forEach { item ->
                                                        copyDocument(item, root, context)
                                                        if (!item.delete()) error("Could not remove item from Recycle Bin")
                                                    }
                                                }
                                            }
                                            selected.clear()
                                            refresh()
                                            notify(if (result.isSuccess) "Restored to Main Storage" else "Restore failed; check storage")
                                        }
                                    }
                                )
                            }
                        } else {
                            DropdownMenuItem(
                                text = { Text("New Folder") },
                                onClick = { showActionMenu = false; showNewFolder = true }
                            )
                            DropdownMenuItem(
                                text = { Text("New File") },
                                onClick = { showActionMenu = false; showCreateFileDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Create PDF") },
                                onClick = { showActionMenu = false; showCreatePdfDialog = true }
                            )
                            if (clipboard.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(if (clipboardIsCut) "Paste / Move here" else "Paste here") },
                                    onClick = {
                                        val destination = currentFolder
                                        val pending = clipboard
                                        val cut = clipboardIsCut
                                        showActionMenu = false
                                        if (destination == null) {
                                            notify("Choose a destination folder first")
                                        } else {
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        pending.forEach { source ->
                                                            if (source.uri != destination.uri && source.parentFile?.uri != destination.uri && !isDescendant(destination, source)) {
                                                                copyDocument(source, destination, context)
                                                                if (cut && !source.delete()) error("Could not remove source after move")
                                                            }
                                                        }
                                                    }
                                                }
                                                if (result.isSuccess) {
                                                    clipboard = emptyList()
                                                    clipboardIsCut = false
                                                    refresh()
                                                    notify(if (cut) "Move completed" else "Paste completed")
                                                } else notify("Paste failed: check folder access and free space")
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            if (!hasAllFilesAccess && rootFolder == null) {
                Spacer(Modifier.height(18.dp))
                Text("Your files, one place", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("To show all normal files and folders from Internal Storage, allow FileMaster to manage all files. Android keeps system-private folders protected.")
                Spacer(Modifier.height(18.dp))
                Button(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }.onFailure {
                        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                            .onFailure { notify("Open Android Settings and allow All files access for FileMaster") }
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Allow access to all files")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) { Text("Use one selected folder instead") }
                Spacer(Modifier.height(8.dp))
                Text("After granting access, return to FileMaster. Main Storage will open the phone's shared Internal Storage.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (activeSection == "Home") {
                Column(Modifier.fillMaxSize()) {
                    if (!hasAllFilesAccess) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Limited storage access", style = MaterialTheme.typography.titleSmall)
                                Text("Main Storage currently shows only the folder you selected. Allow All files access to browse shared Internal Storage.", style = MaterialTheme.typography.bodySmall)
                                Button(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                                    }.onFailure {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                    }
                                }) { Text("Allow full storage access") }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("MAIN STORAGE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(if (hasAllFilesAccess) "Internal Storage" else rootFolder?.name ?: "Selected folder",
                                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val summary = dashboardSummary
                            Text(
                                summary?.let { it.files.toString() + " files • " + it.folders + " folders • " + formatSize(it.bytes) }
                                    ?: "Reading selected folder…",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(if (hasAllFilesAccess) "Counts cover accessible shared Internal Storage." else "Counts are for the selected folder.",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            OutlinedButton(onClick = onPickFolder) { Text("Choose a different folder") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Quick access", style = MaterialTheme.typography.titleLarge)
                    Text("Browse, play and create", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        gridItems(listOf("Main Storage", "Image Viewer", "Video Player", "Music Player", "Documents", "File Creator", "PDF Creator", "Recent", "Favorites", "Recycle Bin")) { shortcut ->
                            val icon = when (shortcut) {
                                "Main Storage" -> Icons.Default.FolderOpen
                                "Image Viewer" -> Icons.Default.ImageIcon
                                "Video Player" -> Icons.Default.VideoLibrary
                                "Music Player" -> Icons.Default.MusicNote
                                "Documents" -> Icons.Default.Description
                                "File Creator" -> Icons.Default.Create
                                "PDF Creator" -> Icons.Default.PictureAsPdf
                                "Recent" -> Icons.Default.History
                                "Favorites" -> Icons.Default.Star
                                else -> Icons.Default.RestoreFromTrash
                            }
                            val hint = when (shortcut) {
                                "Main Storage" -> "All folders and files"
                                "Image Viewer" -> "Photos and pictures"
                                "Video Player" -> "Play video files"
                                "Music Player" -> "Play audio files"
                                "Documents" -> "PDF and documents"
                                "File Creator" -> "Create a text file"
                                "PDF Creator" -> "Make a PDF document"
                                "Recent" -> "Opened files"
                                "Favorites" -> "Saved files"
                                else -> "Restore deleted files"
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth().height(104.dp).clickable {
                                    when (shortcut) {
                                        "Main Storage" -> openSection("Browse")
                                        "Image Viewer" -> openSection("Images")
                                        "Video Player" -> openSection("Videos")
                                        "Music Player" -> openSection("Music")
                                        "Documents" -> openSection("Documents")
                                        "File Creator" -> { newFileName = "New file.txt"; newFileContent = ""; showCreateFileDialog = true }
                                        "PDF Creator" -> { pdfFileName = "Document.pdf"; pdfTitle = ""; pdfBody = ""; showCreatePdfDialog = true }
                                        "Recent" -> openSection("Recent")
                                        "Favorites" -> openSection("Favorites")
                                        "Recycle Bin" -> {
                                            openSection("Browse")
                                            val trash = trashFolder
                                            if (trash != null) folderStack.add(trash) else notify("Recycle Bin is empty")
                                        }
                                    }
                                },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                            ) {
                                Row(
                                    Modifier.fillMaxSize().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(shortcut, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text(if (recursiveSearch) "Search in folders and subfolders" else "Search files") }
                    )
                    if (activeSection == "Browse") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = recursiveSearch, onCheckedChange = { recursiveSearch = it })
                            Text("Include subfolders", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            showFavorites -> "Favorite files"
                            showRecent -> "Recent files"
                            activeSection == "Browse" -> currentFolder?.name ?: "Main Storage"
                            else -> activeSection
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text("\${visibleEntries.size} items • Sorted by $sortMode", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    if (visibleEntries.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Text(if (search.isBlank()) "No files found in this section" else "No matching files")
                        }
                    } else if (gridMode) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(132.dp),
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            gridItems(visibleEntries, key = { it.uri.toString() }) { file ->
                                FileGridItem(file, file.uri in selected, {
                                    if (selected.isNotEmpty()) toggleSelection(selected, file.uri)
                                    else if (file.isDirectory) {
                                        folderStack.add(file)
                                        activeSection = "Browse"
                                        showFavorites = false
                                        showRecent = false
                                        search = ""
                                    } else {
                                        recordRecent(context, file)
                                        when (activeSection) {
                                            "Videos" -> launchMedia(categoryEntries, categoryEntries.indexOf(file), true)
                                            "Music" -> launchMedia(categoryEntries, categoryEntries.indexOf(file), false)
                                            else -> openOrPreview(file)
                                        }
                                    }
                                }, {
                                    if (file.uri !in selected) { selected.clear(); selected.add(file.uri) }
                                    showActionMenu = true
                                }, { toggleSelection(selected, file.uri) })
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f)) {
                            items(visibleEntries, key = { it.uri.toString() }) { file ->
                                FileListItem(file, file.uri in selected, {
                                    if (selected.isNotEmpty()) toggleSelection(selected, file.uri)
                                    else if (file.isDirectory) {
                                        folderStack.add(file)
                                        activeSection = "Browse"
                                        showFavorites = false
                                        showRecent = false
                                        search = ""
                                    } else {
                                        recordRecent(context, file)
                                        when (activeSection) {
                                            "Videos" -> launchMedia(categoryEntries, categoryEntries.indexOf(file), true)
                                            "Music" -> launchMedia(categoryEntries, categoryEntries.indexOf(file), false)
                                            else -> openOrPreview(file)
                                        }
                                    }
                                }, {
                                    if (file.uri !in selected) { selected.clear(); selected.add(file.uri) }
                                    showActionMenu = true
                                }, { toggleSelection(selected, file.uri) })
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    if (previewFile != null && previewIsImage) {
        Dialog(
            onDismissRequest = { previewFile = null; previewBitmap = null; imageEditing = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { previewFile = null; previewBitmap = null; imageEditing = false }) {
                            Icon(Icons.Default.ArrowBack, "Back")
                        }
                        Text(
                            previewFile?.name ?: "Image",
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium
                        )
                        TextButton(onClick = { imageEditing = !imageEditing }) {
                            Text(if (imageEditing) "Done" else "Edit")
                        }
                    }
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            previewLoading -> CircularProgressIndicator()
                            previewError != null -> Text(previewError!!)
                            previewBitmap != null -> Image(
                                bitmap = previewBitmap!!.asImageBitmap(),
                                contentDescription = previewFile?.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit
                            )
                        }
                    }
                    if (imageEditing && previewBitmap != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                TextButton(onClick = { previewBitmap = rotateBitmap(previewBitmap!!, 90f) }) { Text("Rotate ↻") }
                                TextButton(onClick = { previewBitmap = flipBitmap(previewBitmap!!) }) { Text("Flip") }
                                TextButton(onClick = { previewBitmap = cropCenterBitmap(previewBitmap!!, 0.8f) }) { Text("Crop") }
                                TextButton(onClick = {
                                    resizeWidth = previewBitmap!!.width.toString()
                                    resizeHeight = previewBitmap!!.height.toString()
                                    showImageResizeDialog = true
                                }) { Text("Resize") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val source = previewFile
                                        val bitmap = previewBitmap
                                        if (source == null || bitmap == null) notify("Image unavailable")
                                        else scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching { saveBitmapToDocument(context, source, bitmap) }
                                            }
                                            if (result.isSuccess) {
                                                imageEditing = false
                                                notify("Image saved")
                                                onRefresh()
                                            } else notify("Save failed: file may be read-only")
                                        }
                                    }
                                ) { Text("Save") }
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        imageSaveAsName = previewFile?.name ?: "Edited image.jpg"
                                        showImageSaveAsDialog = true
                                    }
                                ) { Text("Save As") }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                val target = previewFile ?: return@TextButton
                                if (favorites.any { it == target.uri }) {
                                    favorites.remove(target.uri)
                                } else favorites.add(target.uri)
                                context.getSharedPreferences("filemaster", android.content.Context.MODE_PRIVATE)
                                    .edit().putStringSet("favorites", favorites.map { it.toString() }.toSet()).apply()
                                notify(if (target.uri in favorites) "Added to Favorites" else "Removed from Favorites")
                            }) { Text(if (previewFile?.uri?.let { it in favorites } == true) "♥" else "♡") }
                            TextButton(onClick = { imageEditing = true }) { Text("Edit") }
                            TextButton(onClick = {
                                val target = previewFile
                                if (target != null) {
                                    imageSaveAsName = target.name ?: "Image copy.jpg"
                                    showImageSaveAsDialog = true
                                }
                            }) { Text("Save As") }
                        }
                    }
                }
            }
        }
    }

    if (previewFile != null && !previewIsImage) {
        AlertDialog(
            onDismissRequest = { previewFile = null; previewBitmap = null; previewEditing = false },
            title = { Text(previewFile?.name ?: "Preview", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                when {
                    previewLoading -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    previewError != null -> Text(previewError!!)
                    previewIsText && previewEditing -> OutlinedTextField(
                        value = previewText,
                        onValueChange = { previewText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 520.dp),
                        label = { Text("Text content") },
                        minLines = 10,
                        maxLines = 20
                    )
                    else -> Text(previewText, modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (previewIsText && !previewLoading && previewError == null) {
                        if (!previewEditing) {
                            TextButton(onClick = { previewEditing = true }) { Text("Edit") }
                        } else {
                            TextButton(onClick = {
                                val target = previewFile
                                if (target == null) notify("File is no longer available")
                                else scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { writeTextDocument(context, target, previewText) }
                                    }
                                    if (result.isSuccess) {
                                        previewEditing = false
                                        notify("Saved to the same file")
                                        onRefresh()
                                    } else notify("Save failed: this location may be read-only")
                                }
                            }) { Text("Save") }
                            TextButton(onClick = {
                                saveAsName = previewFile?.name ?: "Copy.txt"
                                showSaveAsDialog = true
                            }) { Text("Save As") }
                        }
                    }
                    TextButton(onClick = { previewFile = null; previewBitmap = null; previewEditing = false }) { Text("Close") }
                }
            }
        )
    }

    if (showImageSaveAsDialog) {
        AlertDialog(
            onDismissRequest = { showImageSaveAsDialog = false },
            title = { Text("Save image as") },
            text = {
                OutlinedTextField(
                    value = imageSaveAsName,
                    onValueChange = { imageSaveAsName = it },
                    label = { Text("New image name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val source = previewFile
                    val bitmap = previewBitmap
                    val name = imageSaveAsName.trim()
                    if (source == null || bitmap == null || name.isBlank() || name.contains("/") || name.contains("\\\\")) {
                        notify("Enter a valid image name")
                    } else scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val parent = source.parentFile ?: rootFolder ?: error("Destination folder unavailable")
                                saveBitmapAsNewDocument(context, parent, name, bitmap)
                            }
                        }
                        if (result.isSuccess) {
                            showImageSaveAsDialog = false
                            imageEditing = false
                            notify("Saved as a new image; original unchanged")
                            onRefresh()
                        } else notify("Save As failed: check folder access")
                    }
                }) { Text("Save As") }
            },
            dismissButton = { TextButton(onClick = { showImageSaveAsDialog = false }) { Text("Cancel") } }
        )
    }

    if (showImageResizeDialog) {
        AlertDialog(
            onDismissRequest = { showImageResizeDialog = false },
            title = { Text("Resize image") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = resizeWidth, onValueChange = { resizeWidth = it.filter(Char::isDigit) },
                        label = { Text("Width (pixels)") }, singleLine = true)
                    OutlinedTextField(value = resizeHeight, onValueChange = { resizeHeight = it.filter(Char::isDigit) },
                        label = { Text("Height (pixels)") }, singleLine = true)
                    Text("Use a reasonable size to avoid high memory use.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val w = resizeWidth.toIntOrNull()
                    val h = resizeHeight.toIntOrNull()
                    if (w == null || h == null || w !in 1..8192 || h !in 1..8192) notify("Enter width and height from 1 to 8192")
                    else {
                        previewBitmap = resizeBitmap(previewBitmap!!, w, h)
                        showImageResizeDialog = false
                    }
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showImageResizeDialog = false }) { Text("Cancel") } }
        )
    }

    if (showSaveAsDialog) {
        AlertDialog(
            onDismissRequest = { showSaveAsDialog = false },
            title = { Text("Save text as a new file") },
            text = {
                OutlinedTextField(
                    value = saveAsName,
                    onValueChange = { saveAsName = it },
                    label = { Text("New file name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val source = previewFile
                    val name = saveAsName.trim()
                    if (source == null || name.isBlank() || name.contains("/") || name.contains("\\\\")) {
                        notify("Enter a valid file name")
                    } else {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val parent = source.parentFile ?: rootFolder ?: error("Destination folder unavailable")
                                    createTextCopy(context, parent, name, previewText)
                                }
                            }
                            if (result.isSuccess) {
                                showSaveAsDialog = false
                                previewEditing = false
                                notify("Saved as a new file; original unchanged")
                                onRefresh()
                            } else notify("Save As failed: check folder access")
                        }
                    }
                }) { Text("Save As") }
            },
            dismissButton = { TextButton(onClick = { showSaveAsDialog = false }) { Text("Cancel") } }
        )
    }

    if (showCreateFileDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFileDialog = false },
            title = { Text("Create text file") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = newFileName, onValueChange = { newFileName = it },
                        label = { Text("File name") }, singleLine = true)
                    OutlinedTextField(value = newFileContent, onValueChange = { newFileContent = it },
                        label = { Text("Content") }, minLines = 5, maxLines = 8)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val destination = rootFolder
                    val name = newFileName.trim()
                    if (destination == null || name.isBlank() || name.contains("/") || name.contains("\\")) {
                        notify("Enter a valid file name")
                    } else {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { createTextDocument(context, destination, name, newFileContent) }
                            }
                            if (result.isSuccess) {
                                showCreateFileDialog = false
                                refresh()
                                notify("Text file created")
                            } else notify("Could not create file: check storage permission")
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showCreateFileDialog = false }) { Text("Cancel") } }
        )
    }

    if (showCreatePdfDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePdfDialog = false },
            title = { Text("Create PDF") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(value = pdfFileName, onValueChange = { pdfFileName = it },
                        label = { Text("PDF file name") }, singleLine = true)
                    OutlinedTextField(value = pdfTitle, onValueChange = { pdfTitle = it },
                        label = { Text("Document title") }, singleLine = true)
                    OutlinedTextField(value = pdfBody, onValueChange = { pdfBody = it },
                        label = { Text("Write your document") }, minLines = 6, maxLines = 12)
                    Text("The PDF will be saved in the Main Storage root folder.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val destination = rootFolder
                    val name = pdfFileName.trim()
                    if (destination == null || name.isBlank() || name.contains("/") || name.contains("\\") || pdfBody.isBlank()) {
                        notify("Enter a valid name and some document text")
                    } else {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { createPdfDocument(context, destination, name, pdfTitle, pdfBody) }
                            }
                            if (result.isSuccess) {
                                showCreatePdfDialog = false
                                refresh()
                                notify("PDF created successfully")
                            } else notify("Could not create PDF: check storage permission")
                        }
                    }
                }) { Text("Create PDF") }
            },
            dismissButton = { TextButton(onClick = { showCreatePdfDialog = false }) { Text("Cancel") } }
        )
    }

    if (showMediaPlayer && mediaQueue.isNotEmpty()) {
        val playbackKey = mediaQueue.map { it.uri }
        val playback = remember(playbackKey, mediaIndex) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItems(mediaQueue.map { MediaItem.fromUri(it.uri) }, mediaIndex, 0L)
                prepare()
                playWhenReady = true
            }
        }
        DisposableEffect(playback) {
            onDispose { playback.release() }
        }
        var playing by remember(playback) { mutableStateOf(playback.isPlaying) }
        var currentPosition by remember(playback) { mutableLongStateOf(0L) }
        var duration by remember(playback) { mutableLongStateOf(0L) }
        var currentTrackIndex by remember(playback) { mutableIntStateOf(mediaIndex) }
        var playbackSpeed by remember(playback) { mutableFloatStateOf(1f) }
        LaunchedEffect(playback) {
            while (true) {
                playing = playback.isPlaying
                currentPosition = playback.currentPosition.coerceAtLeast(0L)
                duration = playback.duration.takeIf { it > 0L } ?: 0L
                currentTrackIndex = playback.currentMediaItemIndex.coerceAtLeast(0)
                delay(400)
            }
        }
        Dialog(
            onDismissRequest = { showMediaPlayer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.96f),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showMediaPlayer = false }) {
                            Icon(Icons.Default.ArrowBack, "Close player")
                        }
                        Text(
                            mediaQueue.getOrNull(currentTrackIndex)?.name ?: "Media player",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = {
                            playbackSpeed = when (playbackSpeed) {
                                1f -> 1.25f
                                1.25f -> 1.5f
                                1.5f -> 2f
                                else -> 1f
                            }
                            playback.playbackParameters = PlaybackParameters(playbackSpeed)
                        }) { Text("\${playbackSpeed}×") }
                    }
                    if (mediaIsVideo) {
                        AndroidView(
                            factory = { playerContext ->
                                PlayerView(playerContext).apply {
                                    player = playback
                                    useController = true
                                    keepScreenOn = true
                                }
                            },
                            update = { it.player = playback },
                            modifier = Modifier.fillMaxWidth().weight(1f)
                        )
                        Text("Video playback • use the on-screen controls to seek and pause.",
                            modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.MusicNote, null, modifier = Modifier.size(104.dp),
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(20.dp))
                            Text(mediaQueue.getOrNull(currentTrackIndex)?.name ?: "Unknown track",
                                style = MaterialTheme.typography.titleLarge, maxLines = 2,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                overflow = TextOverflow.Ellipsis)
                            Text("FileMaster Music", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(28.dp))
                            Slider(
                                value = if (duration > 0L) (currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                                onValueChange = { value -> if (duration > 0L) playback.seekTo((duration * value).toLong()) }
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatTime(currentPosition), style = MaterialTheme.typography.labelSmall)
                                Text(formatTime(duration), style = MaterialTheme.typography.labelSmall)
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { playback.seekToPreviousMediaItem() }) {
                                    Icon(Icons.Default.SkipPrevious, "Previous track")
                                }
                                IconButton(onClick = { if (playback.isPlaying) playback.pause() else playback.play() },
                                    modifier = Modifier.size(64.dp)) {
                                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        if (playing) "Pause" else "Play", modifier = Modifier.size(42.dp))
                                }
                                IconButton(onClick = { playback.seekToNextMediaItem() }) {
                                    Icon(Icons.Default.SkipNext, "Next track")
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            Text("PLAY QUEUE", modifier = Modifier.align(Alignment.Start),
                                style = MaterialTheme.typography.labelLarge)
                            mediaQueue.take(40).forEachIndexed { index, item ->
                                ListItem(
                                    headlineContent = { Text(item.name ?: "Audio file", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingContent = { Icon(Icons.Default.MusicNote, null) },
                                    trailingContent = { if (index == currentTrackIndex) Icon(Icons.Default.PlayArrow, "Now playing") },
                                    modifier = Modifier.fillMaxWidth().clickable { playback.seekTo(index, 0L); playback.play() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolder) {
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            title = { Text("Create folder") },
            text = { OutlinedTextField(value = folderName, onValueChange = { folderName = it },
                label = { Text("Folder name") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val name = folderName.trim()
                    val created = if (name.isNotEmpty()) currentFolder?.createDirectory(name) else null
                    folderName = ""
                    showNewFolder = false
                    if (created != null) refresh() else notify("Could not create folder")
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolder = false }) { Text("Cancel") } }
        )
    }

    if (infoFile != null) {
        val file = infoFile!!
        AlertDialog(
            onDismissRequest = { infoFile = null },
            title = { Text("Information") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(file.name ?: "Unnamed", style = MaterialTheme.typography.titleMedium)
                    Text(if (file.isDirectory) "Type: Folder" else "Type: ${file.type ?: "File"}")
                    if (!file.isDirectory) Text("Size: ${formatSize(file.length())}")
                    Text("Modified: ${file.lastModified().takeIf { it > 0 }?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unknown"}")
                    Text("Location: ${file.uri}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { infoFile = null }) { Text("Close") } }
        )
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(value = renameValue, onValueChange = { renameValue = it },
                label = { Text("New name") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val file = selectedFiles.singleOrNull()
                    val name = renameValue.trim()
                    val ok = file != null && name.isNotBlank() && !name.contains("/") && file.renameTo(name)
                    showRename = false
                    if (ok) { refresh(); notify("Renamed successfully") }
                    else notify("Rename failed")
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Cancel") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete selected items?") },
            text = { Text(if (isTrashFolder) "Selected items will be permanently deleted." else "Selected items will be moved to the Recycle Bin inside the selected root folder.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    val targets = selectedFiles
                    val deletingFromTrash = isTrashFolder
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                if (deletingFromTrash) {
                                    targets.forEach { item ->
                                        if (!item.delete()) error("Could not permanently delete item")
                                    }
                                } else {
                                    val root = rootFolder
                                        ?: error("Root folder unavailable")
                                    val trash = root.findFile(".FileMaster_Trash")
                                        ?: root.createDirectory(".FileMaster_Trash")
                                        ?: error("Cannot create Recycle Bin")
                                    targets.forEach { item ->
                                        copyDocument(item, trash, context)
                                        if (!item.delete()) error("Could not remove original item")
                                    }
                                }
                            }
                        }
                        refresh()
                        notify(if (result.isSuccess) {
                            if (deletingFromTrash) "Permanently deleted" else "Moved to Recycle Bin"
                        } else "Operation failed; check both folders")
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }


    if (showStorageDialog) {
        val stats = storageSummary
        AlertDialog(
            onDismissRequest = { showStorageDialog = false },
            title = { Text("Storage analysis") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Files: ${stats?.files ?: 0}")
                    Text("Folders: ${stats?.folders ?: 0}")
                    Text("Total size: ${formatSize(stats?.bytes ?: 0L)}")
                    Text("Includes items in the Recycle Bin.")
                }
            },
            confirmButton = {
                TextButton(onClick = { showStorageDialog = false }) { Text("Close") }
            }
        )
    }

    if (showZipDialog) {
        AlertDialog(
            onDismissRequest = { showZipDialog = false },
            title = { Text("Create ZIP archive") },
            text = {
                OutlinedTextField(
                    value = archiveName,
                    onValueChange = { archiveName = it },
                    label = { Text("Archive name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = archiveName.trim()
                    val items = selectedFiles.toList()
                    val destination = currentFolder
                    if (name.isBlank() || items.isEmpty() || destination == null) {
                        notify("Enter a name and select files")
                        showZipDialog = false
                    } else {
                        showZipDialog = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { createZipArchive(items, destination, name, context) }
                            }
                            refresh()
                            notify(if (result.isSuccess) "ZIP archive created" else "Could not create ZIP archive")
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showZipDialog = false }) { Text("Cancel") }
            }
        )
    }
}


private fun createZipArchive(
    files: List<DocumentFile>,
    destination: DocumentFile,
    requestedName: String,
    context: android.content.Context
) {
    require(files.isNotEmpty()) { "No files selected" }
    val fileName = if (requestedName.endsWith(".zip", ignoreCase = true)) requestedName else "$requestedName.zip"
    require(!fileName.contains("/") && !fileName.contains("\\")) { "Invalid archive name" }
    val archive = destination.createFile("application/zip", uniqueName(destination, fileName, false))
        ?: error("Cannot create ZIP file")
    try {
        val output = context.contentResolver.openOutputStream(archive.uri)
            ?: error("Cannot open ZIP output")
        ZipOutputStream(output).use { zip ->
            files.forEach { file ->
                addDocumentToZip(file, file.name ?: "item", zip, context)
            }
        }
    } catch (error: Exception) {
        archive.delete()
        throw error
    }
}

private fun addDocumentToZip(
    file: DocumentFile,
    entryName: String,
    zip: ZipOutputStream,
    context: android.content.Context
) {
    val safeName = entryName.replace("\\", "/").trimStart('/')
    require(safeName.isNotBlank() && safeName.split('/').none { it == ".." }) { "Unsafe archive path" }
    if (file.isDirectory) {
        zip.putNextEntry(ZipEntry("$safeName/"))
        zip.closeEntry()
        file.listFiles().forEach { child ->
            addDocumentToZip(child, "$safeName/${child.name ?: "item"}", zip, context)
        }
    } else {
        zip.putNextEntry(ZipEntry(safeName))
        val input = context.contentResolver.openInputStream(file.uri)
            ?: error("Cannot read ${file.name}")
        input.use { it.copyTo(zip) }
        zip.closeEntry()
    }
}

private fun extractZipArchive(
    archive: DocumentFile,
    destination: DocumentFile,
    context: android.content.Context
) {
    val input = context.contentResolver.openInputStream(archive.uri)
        ?: error("Cannot read ZIP archive")
    ZipInputStream(input).use { zip ->
        var expandedBytes = 0L
        var entry = zip.nextEntry
        while (entry != null) {
            val normalized = entry.name.replace('\\', '/')
            val segments = normalized.split('/').filter { it.isNotBlank() && it != "." }
            if (normalized.startsWith("/") || segments.isEmpty() || segments.any { it == ".." || it.contains(':') }) {
                zip.closeEntry()
                entry = zip.nextEntry
                continue
            }
            var parent = destination
            for (segment in segments.dropLast(1)) {
                val existing = parent.findFile(segment)
                parent = when {
                    existing == null -> parent.createDirectory(segment) ?: error("Cannot create folder")
                    existing.isDirectory -> existing
                    else -> error("A file blocks an extracted folder")
                }
            }
            val leaf = segments.last()
            if (entry.isDirectory || normalized.endsWith("/")) {
                val existing = parent.findFile(leaf)
                if (existing == null) parent.createDirectory(leaf) ?: error("Cannot create folder")
                else if (!existing.isDirectory) error("A file blocks an extracted folder")
            } else {
                val outputName = uniqueName(parent, leaf, false)
                val output = parent.createFile("application/octet-stream", outputName)
                    ?: error("Cannot create extracted file")
                try {
                    val stream = context.contentResolver.openOutputStream(output.uri)
                        ?: error("Cannot open extracted file")
                    stream.use { out ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            expandedBytes += count
                            if (expandedBytes > 2L * 1024L * 1024L * 1024L) {
                                error("Archive expands beyond the 2 GB safety limit")
                            }
                            out.write(buffer, 0, count)
                        }
                    }
                } catch (error: Exception) {
                    output.delete()
                    throw error
                }
            }
            zip.closeEntry()
            entry = zip.nextEntry
        }
    }
}

private fun searchDocuments(root: DocumentFile, query: String): List<DocumentFile> {
    val results = mutableListOf<DocumentFile>()
    val pending = ArrayDeque<DocumentFile>()
    pending.add(root)
    var visited = 0
    while (pending.isNotEmpty() && visited < 10000 && results.size < 1000) {
        val folder = pending.removeFirst()
        val children = try { folder.listFiles().toList() } catch (_: Exception) { emptyList() }
        for (child in children) {
            visited++
            val name = child.name.orEmpty()
            if (name.contains(query, ignoreCase = true)) results.add(child)
            if (child.isDirectory && name != ".FileMaster_Trash" && visited < 10000) {
                pending.add(child)
            }
            if (visited >= 10000 || results.size >= 1000) break
        }
    }
    return results
}

private data class StorageSummary(
    val files: Int,
    val folders: Int,
    val bytes: Long
)

private fun calculateStorage(root: DocumentFile): StorageSummary {
    val pending = mutableListOf(root)
    var fileCount = 0
    var folderCount = 0
    var totalBytes = 0L
    while (pending.isNotEmpty()) {
        val folder = pending.removeAt(pending.lastIndex)
        folder.listFiles().forEach { child ->
            if (child.isDirectory) {
                folderCount++
                pending.add(child)
            } else {
                fileCount++
                totalBytes += child.length().coerceAtLeast(0L)
            }
        }
    }
    return StorageSummary(fileCount, folderCount, totalBytes)
}

private fun toggleSelection(selected: MutableList<Uri>, uri: Uri) {
    if (uri in selected) selected.remove(uri) else selected.add(uri)
}

private fun isDescendant(destination: DocumentFile, source: DocumentFile): Boolean {
    var parent = destination.parentFile
    while (parent != null) {
        if (parent.uri == source.uri) return true
        parent = parent.parentFile
    }
    return false
}

private fun copyDocument(source: DocumentFile, destination: DocumentFile, context: android.content.Context) {
    val name = source.name ?: "Copied item"
    if (source.isDirectory) {
        val target = destination.createDirectory(uniqueName(destination, name, true))
            ?: error("Cannot create destination folder")
        source.listFiles().forEach { child -> copyDocument(child, target, context) }
    } else {
        val mime = context.contentResolver.getType(source.uri) ?: "application/octet-stream"
        val target = destination.createFile(mime, uniqueName(destination, name, false))
            ?: error("Cannot create destination file")
        val input = context.contentResolver.openInputStream(source.uri) ?: error("Cannot read source file")
        val output = context.contentResolver.openOutputStream(target.uri, "w") ?: error("Cannot write destination file")
        input.use { src -> output.use { dst -> src.copyTo(dst) } }
    }
}

private fun uniqueName(destination: DocumentFile, original: String, directory: Boolean): String {
    if (destination.findFile(original) == null) return original
    val dot = if (directory) -1 else original.lastIndexOf('.')
    val base = if (dot > 0) original.substring(0, dot) else original
    val extension = if (dot > 0) original.substring(dot) else ""
    var index = 1
    while (true) {
        val candidate = "$base (copy $index)$extension"
        if (destination.findFile(candidate) == null) return candidate
        index++
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListItem(
    file: DocumentFile,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onIconClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(file.name ?: "Unnamed", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(if (file.isDirectory) "Folder" else "${formatSize(file.length())} • ${file.lastModified().takeIf { it > 0 }?.let { DateFormat.getDateInstance().format(Date(it)) } ?: "File"}")
        },
        leadingContent = {
            IconButton(onClick = onIconClick) {
                Icon(fileTypeIcon(file), if (file.isDirectory) "Select folder" else "Select file")
            }
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = ListItemDefaults.colors(containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridItem(
    file: DocumentFile,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onIconClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().height(112.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = CardDefaults.cardColors(containerColor =
            if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(fileTypeIcon(file), if (file.isDirectory) "Select folder" else "Select file",
                modifier = Modifier.size(32.dp).clickable(onClick = onIconClick),
                tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Text(file.name ?: "Unnamed", maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun fileTypeIcon(file: DocumentFile): androidx.compose.ui.graphics.vector.ImageVector {
    if (file.isDirectory) return Icons.Default.Folder
    return when (file.name.orEmpty().substringAfterLast(".", "").lowercase()) {
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif" -> Icons.Default.ImageIcon
        "mp4", "mkv", "webm", "3gp", "avi", "mov", "m4v", "ts" -> Icons.Default.VideoLibrary
        "mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr", "mid", "midi" -> Icons.Default.MusicNote
        "pdf" -> Icons.Default.PictureAsPdf
        "zip", "7z", "rar", "tar", "gz", "bz2", "xz" -> Icons.Default.FolderOpen
        "txt", "md", "json", "xml", "csv", "log", "kt", "java", "js", "css", "html", "htm", "py", "yaml", "yml", "ini", "properties" -> Icons.Default.Create
        else -> Icons.Default.Description
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "${bytes} B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

private fun findCategoryDocuments(
    context: android.content.Context,
    root: DocumentFile?,
    category: String
): List<DocumentFile> {
    val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    val videoExt = setOf("mp4", "mkv", "webm", "3gp", "avi", "mov", "m4v", "ts", "mpeg", "mpg")
    val audioExt = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr", "mid", "midi", "wma")
    val documentExt = setOf(
        "pdf", "txt", "md", "rtf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "odt", "ods", "odp", "csv", "json", "xml", "html", "htm", "epub"
    )
    fun matches(name: String, mimeValue: String?): Boolean {
        val ext = name.substringAfterLast(".", "").lowercase()
        val mime = mimeValue.orEmpty().lowercase()
        return when (category) {
            "Images" -> mime.startsWith("image/") || ext in imageExt
            "Videos" -> mime.startsWith("video/") || ext in videoExt
            "Music" -> mime.startsWith("audio/") || ext in audioExt
            "Documents" -> mime.startsWith("text/") || mime == "application/pdf" ||
                mime.contains("document") || mime.contains("spreadsheet") ||
                mime.contains("presentation") || ext in documentExt
            else -> false
        }
    }

    // Scan the storage tree directly instead of depending on MediaStore's indexed rows.
    // This also finds documents and media on devices where MediaStore permissions/indexing differ.
    val results = LinkedHashMap<String, DocumentFile>()
    if (root != null) {
        val pending = ArrayDeque<DocumentFile>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited < 100000 && results.size < 20000) {
            val folder = pending.removeFirst()
            val children = runCatching { folder.listFiles().toList() }.getOrDefault(emptyList())
            for (child in children) {
                visited++
                if (child.isDirectory) {
                    if (child.name != ".FileMaster_Trash") pending.add(child)
                } else {
                    val name = child.name.orEmpty()
                    if (matches(name, child.type)) results[child.uri.toString()] = child
                }
                if (visited >= 100000 || results.size >= 20000) break
            }
        }
    }
    return results.values.sortedBy { it.name.orEmpty().lowercase() }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}

private fun createTextDocument(
    context: android.content.Context,
    destination: DocumentFile,
    requestedName: String,
    content: String
) {
    val fileName = if (requestedName.contains(".")) requestedName else "$requestedName.txt"
    require(fileName.isNotBlank() && !fileName.contains("/") && !fileName.contains("\\"))
    val target = destination.createFile("text/plain", uniqueName(destination, fileName, false))
        ?: error("Cannot create text file")
    try {
        val output = context.contentResolver.openOutputStream(target.uri, "w")
            ?: error("Cannot write text file")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    } catch (error: Exception) {
        target.delete()
        throw error
    }
}

private fun createPdfDocument(
    context: android.content.Context,
    destination: DocumentFile,
    requestedName: String,
    titleText: String,
    bodyText: String
) {
    val fileName = if (requestedName.endsWith(".pdf", ignoreCase = true)) requestedName else "$requestedName.pdf"
    require(fileName.isNotBlank() && !fileName.contains("/") && !fileName.contains("\\"))
    require(bodyText.length <= 500000) { "Document text is too long" }
    val target = destination.createFile("application/pdf", uniqueName(destination, fileName, false))
        ?: error("Cannot create PDF file")
    val document = PdfDocument()
    try {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 48f
        val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 23f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        val bodyPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas
        var y = 76f
        val heading = titleText.trim().ifBlank { fileName.removeSuffix(".pdf") }
        wrapPdfLines(heading, titlePaint, pageWidth - margin * 2).forEach { line ->
            if (y > pageHeight - margin) {
                document.finishPage(page)
                pageNumber++
                page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                y = 64f
            }
            canvas.drawText(line, margin, y, titlePaint)
            y += 31f
        }
        y += 16f
        wrapPdfLines(bodyText, bodyPaint, pageWidth - margin * 2).forEach { line ->
            if (y > pageHeight - margin) {
                document.finishPage(page)
                pageNumber++
                page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                y = 64f
            }
            canvas.drawText(line, margin, y, bodyPaint)
            y += 20f
        }
        document.finishPage(page)
        val output = context.contentResolver.openOutputStream(target.uri, "w")
            ?: error("Cannot open PDF output")
        output.use { document.writeTo(it) }
    } catch (error: Exception) {
        target.delete()
        throw error
    } finally {
        document.close()
    }
}

private fun wrapPdfLines(text: String, paint: android.graphics.Paint, maxWidth: Float): List<String> {
    val lines = mutableListOf<String>()
    text.replace("\r\n", "\n").split('\n').forEach { paragraph ->
        if (paragraph.isBlank()) {
            lines.add("")
        } else {
            var current = ""
            paragraph.trim().split(Regex("\\s+")).forEach { word ->
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (current.isNotEmpty() && paint.measureText(candidate) > maxWidth) {
                    lines.add(current)
                    current = word
                } else current = candidate
            }
            lines.add(current)
        }
    }
    return lines
}

private fun writeTextDocument(context: android.content.Context, file: DocumentFile, content: String) {
    require(content.length <= 2_000_000) { "Text editor supports files up to 2 MB." }
    val output = context.contentResolver.openOutputStream(file.uri, "wt")
        ?: context.contentResolver.openOutputStream(file.uri, "w")
        ?: error("Cannot write to this file")
    output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
}

private fun createTextCopy(
    context: android.content.Context,
    destination: DocumentFile,
    requestedName: String,
    content: String
) {
    require(content.length <= 2_000_000) { "Text editor supports files up to 2 MB." }
    require(requestedName.isNotBlank() && !requestedName.contains("/") && !requestedName.contains("\\\\"))
    val target = destination.createFile("text/plain", uniqueName(destination, requestedName, false))
        ?: error("Cannot create new text file")
    try {
        val output = context.contentResolver.openOutputStream(target.uri, "w")
            ?: error("Cannot write new text file")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    } catch (error: Exception) {
        target.delete()
        throw error
    }
}

private fun readTextPreview(context: android.content.Context, file: DocumentFile): String {
    require(file.length() <= 1024L * 1024L) { "Text preview is limited to files up to 1 MB." }
    val input = context.contentResolver.openInputStream(file.uri) ?: error("Cannot open file")
    return input.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun flipBitmap(source: Bitmap): Bitmap {
    val matrix = Matrix().apply { postScale(-1f, 1f) }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun cropCenterBitmap(source: Bitmap, percent: Float): Bitmap {
    val fraction = percent.coerceIn(0.1f, 1f)
    val width = (source.width * fraction).toInt().coerceAtLeast(1)
    val height = (source.height * fraction).toInt().coerceAtLeast(1)
    val left = (source.width - width) / 2
    val top = (source.height - height) / 2
    return Bitmap.createBitmap(source, left, top, width, height)
}

private fun resizeBitmap(source: Bitmap, width: Int, height: Int): Bitmap {
    return Bitmap.createScaledBitmap(source, width, height, true)
}

private fun imageFormat(name: String): Bitmap.CompressFormat {
    return when (name.substringAfterLast(".", "").lowercase()) {
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> Bitmap.CompressFormat.WEBP
        else -> Bitmap.CompressFormat.JPEG
    }
}

private fun imageMime(name: String): String {
    return when (name.substringAfterLast(".", "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }
}

private fun writeBitmap(context: android.content.Context, uri: Uri, name: String, bitmap: Bitmap) {
    val output = context.contentResolver.openOutputStream(uri, "wt")
        ?: context.contentResolver.openOutputStream(uri, "w")
        ?: error("Cannot write image")
    output.use { stream ->
        val ok = bitmap.compress(imageFormat(name), 95, stream)
        if (!ok) error("Image encoding failed")
        stream.flush()
    }
}

private fun saveBitmapToDocument(context: android.content.Context, target: DocumentFile, bitmap: Bitmap) {
    require(target.name.orEmpty().substringAfterLast(".", "").lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
        "Saving this image format in-place is not supported. Use Save As with JPG, PNG or WEBP."
    }
    writeBitmap(context, target.uri, target.name ?: "image.jpg", bitmap)
}

private fun saveBitmapAsNewDocument(
    context: android.content.Context,
    destination: DocumentFile,
    requestedName: String,
    bitmap: Bitmap
) {
    val name = if (requestedName.contains(".")) requestedName else "$requestedName.jpg"
    require(name.isNotBlank() && !name.contains("/") && !name.contains("\\\\"))
    require(name.substringAfterLast(".", "").lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
        "Save As supports JPG, PNG and WEBP images."
    }
    val target = destination.createFile(imageMime(name), uniqueName(destination, name, false))
        ?: error("Cannot create new image")
    try {
        writeBitmap(context, target.uri, target.name ?: name, bitmap)
    } catch (error: Exception) {
        target.delete()
        throw error
    }
}

private fun readImagePreview(context: android.content.Context, uri: Uri): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun recordRecent(context: android.content.Context, file: DocumentFile) {
    val prefs = context.getSharedPreferences("filemaster", android.content.Context.MODE_PRIVATE)
    val recent = prefs.getString("recent_files", "").orEmpty().lineSequence().filter { it.isNotBlank() }
        .filterNot { it == file.uri.toString() }.toMutableList()
    recent.add(0, file.uri.toString())
    prefs.edit().putString("recent_files", recent.take(30).joinToString("\n")).apply()
}
