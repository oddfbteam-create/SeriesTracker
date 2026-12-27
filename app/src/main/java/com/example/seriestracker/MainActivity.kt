package com.example.seriestracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
            val isDark = isSystemInDarkTheme()
            val colorScheme = if (isDark) darkColorScheme() else lightColorScheme()

            MaterialTheme(colorScheme = colorScheme) {
                var currentUri by remember { mutableStateOf(savedRoot) }
                val backStack = remember { mutableStateListOf<Uri>() }
                var watchedSet by remember {
                    mutableStateOf(prefs.getStringSet("watched_keys", emptySet())?.toSet() ?: emptySet())
                }
                val context = LocalContext.current

                val goBack = {
                    if (backStack.isNotEmpty()) {
                        currentUri = backStack.removeAt(backStack.lastIndex)
                    }
                }

                BackHandler(enabled = backStack.isNotEmpty()) {
                    goBack()
                }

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
                        backStack.clear()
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

                val watchedColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
                val unwatchedColor = MaterialTheme.colorScheme.onSurfaceVariant

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Scaffold(
                        topBar = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (backStack.isNotEmpty()) {
                                        IconButton(onClick = { goBack() }) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                                contentDescription = "חזור"
                                            )
                                        }
                                    }
                                    Text("מעקב סדרות", style = MaterialTheme.typography.titleLarge)
                                }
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
                                    val movieIconTint = if (isWatched) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                    val textColor = if (!item.isDirectory && isWatched) {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (item.isDirectory) {
                                                    currentUri?.let { backStack.add(it) }
                                                    currentUri = item.uri
                                                } else {
                                                    openInMx(item)
                                                }
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (item.isDirectory) {
                                            Icon(
                                                imageVector = Icons.Outlined.Folder,
                                                contentDescription = "תיקייה",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                        } else {
                                            IconButton(onClick = { toggleWatched(item.key) }) {
                                                Icon(
                                                    imageVector = if (isWatched) {
                                                        Icons.Outlined.CheckCircle
                                                    } else {
                                                        Icons.Outlined.RadioButtonUnchecked
                                                    },
                                                    contentDescription = if (isWatched) "נצפה" else "לא נצפה",
                                                    tint = if (isWatched) watchedColor else unwatchedColor
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Outlined.Movie,
                                                contentDescription = "פרק",
                                                tint = movieIconTint,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                        }
                                        Text(
                                            text = item.name,
                                            color = textColor,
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
