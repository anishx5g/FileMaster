package app.filemaster

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import java.text.DateFormat
import java.util.Date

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
                selectedTree = uri
                refreshKey++
            } catch (_: SecurityException) {
                selectedTree = uri
                refreshKey++
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var dark by remember { mutableStateOf(true) }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                FileMasterScreen(
                    rootUri = selectedTree,
                    refreshKey = refreshKey,
                    onPickFolder = { folderPicker.launch(null) },
                    onRefresh = { refreshKey++ },
                    onCreateFolder = { name ->
                        selectedTree?.let { DocumentFile.fromTreeUri(this, it)?.createDirectory(name) }
                        refreshKey++
                    },
                    onToggleTheme = { dark = !dark },
                    onOpenFile = { file ->
                        try {
                            val mime = contentResolver.getType(file.uri) ?: "*/*"
                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(file.uri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (_: Exception) {
                            // No compatible viewer is installed, or Android denied access.
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileMasterScreen(
    rootUri: Uri?,
    refreshKey: Int,
    onPickFolder: () -> Unit,
    onRefresh: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onOpenFile: (DocumentFile) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var gridMode by remember { mutableStateOf(false) }
    val folderStack = remember(rootUri) { mutableStateListOf<DocumentFile>() }

    LaunchedEffect(rootUri) {
        folderStack.clear()
        rootUri?.let { DocumentFile.fromTreeUri(AppContextHolder.context, it) }?.let(folderStack::add)
        search = ""
    }

    val currentFolder = folderStack.lastOrNull()
    val allEntries = remember(currentFolder?.uri, refreshKey) {
        currentFolder?.listFiles()
            ?.sortedWith(compareBy<DocumentFile> { !it.isDirectory }.thenBy { it.name.orEmpty().lowercase() })
            ?: emptyList()
    }
    val visibleEntries = remember(allEntries, search) {
        if (search.isBlank()) allEntries
        else allEntries.filter { it.name.orEmpty().contains(search.trim(), ignoreCase = true) }
    }

    BackHandler(enabled = folderStack.size > 1) {
        folderStack.removeAt(folderStack.lastIndex)
        search = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("FileMaster") },
                navigationIcon = {
                    if (folderStack.size > 1) {
                        IconButton(onClick = {
                            folderStack.removeAt(folderStack.lastIndex)
                            search = ""
                        }) { Icon(Icons.Default.ArrowBack, "Back") }
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh") }
                    IconButton(onClick = { gridMode = !gridMode }) {
                        Icon(if (gridMode) Icons.Default.ViewList else Icons.Default.GridView, "Change view")
                    }
                    TextButton(onClick = onToggleTheme) { Text("Theme") }
                }
            )
        },
        floatingActionButton = {
            if (rootUri != null) {
                FloatingActionButton(onClick = { showDialog = true }) {
                    Icon(Icons.Default.CreateNewFolder, "New folder")
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Text("Offline File Manager", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.FolderOpen, null)
                Spacer(Modifier.width(8.dp))
                Text(if (rootUri == null) "Choose a folder" else "Change folder")
            }

            if (rootUri == null) {
                Spacer(Modifier.height(16.dp))
                Text("Choose a folder to grant FileMaster access. Android controls which folders can be selected.")
            } else {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text("Search in this folder") }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = currentFolder?.name ?: "Selected folder",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("${visibleEntries.size} items", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))

                if (visibleEntries.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(if (search.isBlank()) "This folder is empty" else "No matching files")
                    }
                } else if (gridMode) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(132.dp),
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        gridItems(visibleEntries, key = { it.uri.toString() }) { file ->
                            FileGridItem(file) {
                                if (file.isDirectory) {
                                    folderStack.add(file)
                                    search = ""
                                } else onOpenFile(file)
                            }
                        }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(visibleEntries, key = { it.uri.toString() }) { file ->
                            FileListItem(file) {
                                if (file.isDirectory) {
                                    folderStack.add(file)
                                    search = ""
                                } else onOpenFile(file)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Create folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = folderName.trim()
                    if (name.isNotEmpty()) {
                        currentFolder?.createDirectory(name)
                        onRefresh()
                    }
                    folderName = ""
                    showDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FileListItem(file: DocumentFile, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(file.name ?: "Unnamed", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(if (file.isDirectory) "Folder" else "${formatSize(file.length())} • ${file.lastModified().takeIf { it > 0 }?.let { DateFormat.getDateInstance().format(Date(it)) } ?: "File"}")
        },
        leadingContent = {
            Icon(if (file.isDirectory) Icons.Default.Folder else Icons.Default.Description, null)
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun FileGridItem(file: DocumentFile, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().height(112.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                if (file.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                null,
                modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Text(file.name ?: "Unnamed", maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall)
        }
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
