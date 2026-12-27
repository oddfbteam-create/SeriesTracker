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
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .height(56.dp)
                                            .widthIn(min = 120.dp, max = 220.dp)
                                    )
                                }
                                OutlinedButton(
                                    onClick = { folderPicker.launch(currentUri) },
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("בחר תיקייה", style = MaterialTheme.typography.labelLarge)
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
                                                    currentUriState = item.uri
                                                } else {
                                                    openInMx(item)
                                                }
                                            }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (item.isDirectory) {
                                            Image(
                                                painter = painterResource(id = R.drawable.ic_folder_vid),
                                                contentDescription = "תיקייה",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.size(32.dp)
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
                                                    tint = if (isWatched) watchedCheckColor else unwatchedColor
                                                )
                                            }
                                            VideoThumb(
                                                uri = item.uri,
                                                cacheKey = item.key,
                                                isWatched = isWatched,
                                                modifier = Modifier
                                                    .width(68.dp)
                                                    .height(40.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentUriState?.let { outState.putString(STATE_CURRENT_URI, it.toString()) }
        outState.putStringArrayList(
            STATE_BACK_STACK,
            ArrayList(backStackState.map { it.toString() })
        )
    }
}

private fun isInterestingFrame(bitmap: Bitmap): Boolean {
    val sampleW = 16
    val sampleH = 9
    val scaled = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, false)
    val pixels = IntArray(sampleW * sampleH)
    scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
    if (scaled !== bitmap) scaled.recycle()

    var sumLuma = 0.0
    var sumSq = 0.0
    for (p in pixels) {
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        sumLuma += luma
        sumSq += luma * luma
    }
    val n = pixels.size.toDouble()
    val mean = sumLuma / n
    val variance = (sumSq / n) - (mean * mean)
    return mean > 18.0 && variance > 140.0
}

@Composable
private fun VideoThumb(
    uri: Uri,
    cacheKey: String,
    isWatched: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cached = remember(cacheKey) { ThumbCache.cache.get(cacheKey) }
    val thumb by produceState<Bitmap?>(initialValue = cached, key1 = cacheKey) {
        if (cached != null) {
            value = cached
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L

                val candidatesUs = if (durationMs > 15_000L) {
                    val dUs = durationMs * 1000L
                    listOf(
                        (dUs * 0.14).toLong(),
                        (dUs * 0.26).toLong(),
                        (dUs * 0.42).toLong(),
                        (dUs * 0.58).toLong()
                    )
                } else {
                    listOf(18_000_000L, 45_000_000L, 90_000_000L, 5_000_000L)
                }

                var fallback: Bitmap? = null
                var chosen: Bitmap? = null
                for (tUs in candidatesUs) {
                    val frame = retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: continue
                    if (fallback == null) fallback = frame
                    if (isInterestingFrame(frame)) {
                        chosen = frame
                        break
                    }
                }
                chosen ?: fallback ?: retriever.frameAtTime
            } catch (_: Throwable) {
                null
            } finally {
                try {
                    retriever.release()
                } catch (_: Throwable) {
                }
            }
        }
        if (decoded != null) {
            ThumbCache.cache.put(cacheKey, decoded)
            value = decoded
        }
    }

    val mediaAlpha = if (isWatched) 0.45f else 1f
    if (thumb != null) {
        Image(
            bitmap = thumb!!.asImageBitmap(),
            contentDescription = "תצוגה מקדימה של פרק",
            contentScale = ContentScale.Crop,
            modifier = modifier.alpha(mediaAlpha)
        )
    } else {
        Box(
            modifier = modifier.alpha(if (isWatched) 0.55f else 1f),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Movie,
                contentDescription = "פרק",
                tint = if (isWatched) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(22.dp)
            )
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
