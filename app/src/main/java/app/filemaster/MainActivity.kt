package app.filemaster

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile

class MainActivity : ComponentActivity() {
    private var selectedTree by mutableStateOf<Uri?>(null)
    private var refreshKey by mutableIntStateOf(0)
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            selectedTree = uri; refreshKey++
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var dark by remember { mutableStateOf(true) }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                FileMasterScreen(selectedTree, refreshKey, { folderPicker.launch(null) }, { refreshKey++ }, { name ->
                    selectedTree?.let { DocumentFile.fromTreeUri(this, it)?.createDirectory(name) }; refreshKey++
                }, { dark = !dark })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileMasterScreen(rootUri: Uri?, refreshKey: Int, onPickFolder: () -> Unit, onRefresh: () -> Unit, onCreateFolder: (String) -> Unit, onToggleTheme: () -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    val root = remember(rootUri, refreshKey) { rootUri?.let { DocumentFile.fromTreeUri(AppContextHolder.context, it) } }
    val entries = remember(rootUri, refreshKey) { root?.listFiles()?.sortedWith(compareBy<DocumentFile> { !it.isDirectory }.thenBy { it.name?.lowercase() }) ?: emptyList() }
    Scaffold(topBar = { TopAppBar(title = { Text("FileMaster") }, actions = {
        IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh") }
        TextButton(onClick = onToggleTheme) { Text("Theme") }
    }) }, floatingActionButton = { FloatingActionButton(onClick = { showDialog = true }) { Icon(Icons.Default.CreateNewFolder, "New folder") } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("Offline File Manager", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(if (rootUri == null) "Choose a folder" else "Change folder")
            }
            Spacer(Modifier.height(12.dp))
            if (rootUri == null) Text("Choose a folder to grant FileMaster access. Android controls which folders can be selected.") else {
                Text("${entries.size} items", style = MaterialTheme.typography.labelLarge)
                LazyColumn { items(entries, key = { it.uri.toString() }) { file ->
                    ListItem(headlineContent = { Text(file.name ?: "Unnamed") }, supportingContent = { Text(if (file.isDirectory) "Folder" else "${file.length()} bytes") }, leadingContent = { Icon(Icons.Default.FolderOpen, null) }, modifier = Modifier.clickable { /* Nested navigation is a later milestone. */ })
                    HorizontalDivider()
                } }
            }
        }
    }
    if (showDialog) AlertDialog(onDismissRequest = { showDialog = false }, title = { Text("Create folder") },
        text = { OutlinedTextField(value = folderName, onValueChange = { folderName = it }, label = { Text("Folder name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { val name = folderName.trim(); if (name.isNotEmpty()) onCreateFolder(name); folderName = ""; showDialog = false }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { showDialog = false }) { Text("Cancel") } })
}
