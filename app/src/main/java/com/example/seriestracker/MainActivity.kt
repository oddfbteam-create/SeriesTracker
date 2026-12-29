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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.text.style.TextOverflow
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

private fun buildEntryKey(parentUri: Uri, name: String, isDirectory: Boolean, length: Long): String {
    return if (isDirectory) "dir_${parentUri}_${name}" else "file_${parentUri}_${name}_${length}"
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

                var lastEpisodeKey by rememberSaveable {
                    mutableStateOf(prefs.getString("last_episode_key", null))
                }
                var lastSeriesKey by rememberSaveable {
                    mutableStateOf(prefs.getString("last_series_key", null))
                }
                var lastEpisodeName by rememberSaveable {
                    mutableStateOf(prefs.getString("last_episode_name", null))
                }
                var lastSeriesName by rememberSaveable {
                    mutableStateOf(prefs.getString("last_series_name", null))
                }
                var lastEpisodeUri by rememberSaveable {
                    mutableStateOf(prefs.getString("last_episode_uri", null))
                }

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

                fun launchMxIntent(uri: Uri) {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "video/*")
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

                fun recordLastPlayed(entry: MediaEntry) {
                    val activeFolderUri = currentUri ?: return
                    val seriesUri = if (backStack.isNotEmpty()) activeFolderUri else null
                    val seriesKey = seriesUri?.let { "dir_${it}" }
                    val seriesName = seriesUri?.let { uri ->
                        DocumentFile.fromSingleUri(context, uri)?.name
                            ?: uri.lastPathSegment?.substringAfterLast(':')
                    }

                    lastEpisodeKey = entry.key
                    lastEpisodeName = entry.name
                    lastEpisodeUri = entry.uri.toString()
                    lastSeriesKey = seriesKey
                    lastSeriesName = seriesName

                    prefs.edit()
                        .putString("last_episode_key", entry.key)
                        .putString("last_episode_name", entry.name)
                        .putString("last_episode_uri", entry.uri.toString())
                        .putString("last_series_key", seriesKey)
                        .putString("last_series_name", seriesName)
                        .apply()
                }

                fun openInMx(entry: MediaEntry) {
                    recordLastPlayed(entry)
                    launchMxIntent(entry.uri)
                }

                val watchedCheckColor = if (isDark) Color(0xFF7A7A7A) else Color(0xFF9CA3AF)
                val unwatchedColor = MaterialTheme.colorScheme.onSurfaceVariant
                val lastHighlightBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.22f else 0.35f)
                val lastAccent = MaterialTheme.colorScheme.primary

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
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                            ) {
                                val lastEpUriStr = lastEpisodeUri
                                val lastEpNameStr = lastEpisodeName
                                if (lastEpUriStr != null && lastEpNameStr != null) {
                                    val resumeUri = remember(lastEpUriStr) { Uri.parse(lastEpUriStr) }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                            .clickable { launchMxIntent(resumeUri) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = lastHighlightBg,
                                        border = BorderStroke(1.dp, lastAccent.copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.PlayArrow,
                                                contentDescription = "המשך צפייה",
                                                tint = lastAccent,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "אחרון שנצפה",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = lastAccent
                                                )
                                                val subtitle = if (!lastSeriesName.isNullOrBlank()) {
                                                    "$lastSeriesName • $lastEpNameStr"
                                                } else {
                                                    lastEpNameStr
                                                }
                                                Text(
                                                    text = subtitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                val lastEpKey = lastEpisodeKey

                                LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    items(
                                        items = entries,
                                        key = { entry -> entry.key }
                                    ) { entry ->
                                        val isWatched = entry.key in watchedSet
                                        val isLastEpisode = !entry.isDirectory && entry.key == lastEpKey
                                        val isLastSeries = entry.isDirectory && (
                                            entry.key == lastSeriesKey ||
                                                (!lastEpKey.isNullOrBlank() && lastEpKey.startsWith("file_${entry.uri}_"))
                                            )

                                        val textColor = if (!entry.isDirectory && isWatched) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }

                                        val rowModifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (isLastEpisode || isLastSeries) {
                                                    Modifier
                                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(lastHighlightBg)
                                                        .border(
                                                            1.dp,
                                                            lastAccent.copy(alpha = 0.45f),
                                                            RoundedCornerShape(8.dp)
                                                        )
                                                } else {
                                                    Modifier
                                                }
                                            )
                                            .clickable {
                                                if (entry.isDirectory)
