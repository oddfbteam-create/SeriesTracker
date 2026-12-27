package com.example.seriestracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile

data class MediaEntry(
    val name: String,
    val uri: Uri,
    val isDirectory: Boolean,
    val key: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("watched_prefs", MODE_PRIVATE)
        val savedRoot = prefs.getString("root_uri", null)?.let { Uri.parse(it) }

        setContent {
            var currentUri by remember { mutableStateOf(savedRoot) }
            var watchedSet by remember {
                mutableStateOf(prefs.getStringSet("watched_keys", emptySet())?.toSet() ?: emptySet())
            }
            val context = LocalContext.current

            val folderPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri ->
                if (uri != null) {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    try {
                        context.contentResolver.takePersistableUriPermission(uri, flags)
                    } catch (_: SecurityException) {
                    }
                    prefs.edit().putString("root_uri", uri.toString()).apply()
                    currentUri = uri
                }
            }

            val entries = remember(currentUri) {
    (context as? ComponentActivity)?.let { activity ->
        loadEntries(activity, currentUri)
    } ?: emptyList()
}


            fun toggleWatched(key: String) {
                val updated = watchedSet.toMutableSet().apply {
                    if (contains(key)) remove(key) else add(key)
                }
                watchedSet = updated
                prefs.edit().putStringSet("watched_keys", updated).apply()
            }

            fun openInMx(entry: MediaEntry) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(entry.uri, "video/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val packages = listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad")
                val targetPkg = packages.firstOrNull { pkg ->
                    intent.setPackage(pkg)
                    intent.resolveActivity(context.packageManager) != null
                }
                if (targetPkg != null) {
                    intent.setPackage(targetPkg)
                } else {
                    intent.setPackage(null)
                }
                context.startActivity(intent)
            }

            Scaffold(
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("מעקב סדרות", style = MaterialTheme.typography.titleLarge)
                        Button(onClick = { folderPicker.launch(currentUri) }) {
                            Text("בחר תיקייה")
                        }
                    }
                }
            ) { padding ->
                if (currentUri == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("לחץ על 'בחר תיקייה' כדי לבחור את תיקיית הסדרות")
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        items(entries, key = { it.key }) { item ->
                            val isWatched = item.key in watchedSet
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (item.isDirectory) {
                                            currentUri = item.uri
                                        } else {
                                            openInMx(item)
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!item.isDirectory) {
                                    IconButton(onClick = { toggleWatched(item.key) }) {
                                        Icon(
                                            imageVector = if (isWatched) {
                                                Icons.Outlined.CheckCircle
                                            } else {
                                                Icons.Outlined.RadioButtonUnchecked
                                            },
                                            contentDescription = if (isWatched) "נצפה" else "לא נצפה"
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text(
                                    text = if (item.isDirectory) "[תיקייה] ${item.name}" else item.name,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    private fun loadEntries(context: ComponentActivity, treeUri: Uri?): List<MediaEntry> {
        if (treeUri == null) return emptyList()
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val videoExts = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm")

        return root.listFiles()
            .filter { file ->
                val name = file.name ?: return@filter false
                if (file.isDirectory) true
                else {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    ext in videoExts
                }
            }
            .map { file ->
                val name = file.name ?: "unknown"
                val key = "${treeUri}_${name}_${file.length()}"
                MediaEntry(name = name, uri = file.uri, isDirectory = file.isDirectory, key = key)
            }
            .sortedWith(compareBy<MediaEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }
}
