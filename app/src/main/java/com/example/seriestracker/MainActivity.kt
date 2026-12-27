package com.example.seriestracker

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaEntry(
    val name: String,
    val uri: Uri,
    val isDirectory: Boolean,
    val key: String
)

private object ThumbCache {
    private val maxKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 8L).toInt().coerceAtLeast(1024)
    val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
}

class MainActivity : ComponentActivity() {

    private companion object {
        const val STATE_CURRENT_URI = "state_current_uri"
        const val STATE_BACK_STACK = "state_back_stack"
    }

    private var currentUriState by mutableStateOf<Uri?>(null)
    private val backStackState = mutableStateListOf<Uri>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("watched_prefs", MODE_PRIVATE)
        val savedRoot = prefs.getString("root_uri", null)?.let { Uri.parse(it) }

        if (savedInstanceState != null) {
            val restoredCurrent = savedInstanceState.getString(STATE_CURRENT_URI)?.let { Uri.parse(it) }
            currentUriState = restoredCurrent ?: savedRoot

            backStackState.clear()
            val restoredStack = savedInstanceState.getStringArrayList(STATE_BACK_STACK).orEmpty()
            restoredStack.mapTo(backStackState) { Uri.parse(it) }
        } else {
            currentUriState = savedRoot
        }

        setContent {
            val isDark = isSystemInDarkTheme()
            val colorScheme = if (isDark) darkColorScheme() else lightColorScheme()

            MaterialTheme(colorScheme = colorScheme) {
                var currentUri by remember { mutableStateOf(currentUriState) }
                val backStack = backStackState
                var watchedList by rememberSaveable {
                    mutableStateOf(
                        prefs.getStringSet("watched_keys", emptySet())?.toList().orEmpty()
                    )
                }
                val watchedSet = remember(watchedList) { watchedList.toSet() }
                val context = LocalContext.current

                LaunchedEffect(currentUri) {
                    currentUriState = currentUri
                }

                val goBack = {
                    if (backStack.isNotEmpty()) {
                        val prev = backStack.removeAt(backStack.lastIndex)
                        currentUri = prev
                        currentUriState = prev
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
                        currentUriState = uri
                    }
                }

                val entries = remember(currentUri) {
                    loadEntries(this@MainActivity, currentUri)
                }

                fun toggleWatched(key: String) {
                    val updated = watchedList.toMutableSet().apply {
                        if (contains(key)) remove(key) else add(key)
                    }
                    watchedList = updated.toList()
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

                val watchedCheckColor = if (isDark) Color(0xFF7A7A7A) else Color(0xFF9CA3AF)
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
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_vid_title),
                                        contentDescription = "Vid",
                               
