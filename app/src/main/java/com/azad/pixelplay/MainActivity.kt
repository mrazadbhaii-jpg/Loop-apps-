package com.azad.pixelplay

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

data class Song(val id: Long, val title: String, val artist: String, val durationMs: Long, val uri: Uri, val albumId: Long)
data class VideoItem(val id: Long, val title: String, val durationMs: Long, val uri: Uri)

val DeepRed = Color(0xFF2A0208)
val MidRed = Color(0xFF8A0E1A)
val BrightRed = Color(0xFFFF3B4E)
val Glass = Color.White.copy(alpha = 0.09f)
val GlassBorder = Color.White.copy(alpha = 0.22f)

fun fmt(ms: Long): String {
    val s = TimeUnit.MILLISECONDS.toSeconds(ms.coerceAtLeast(0))
    return "%d:%02d".format(s / 60, s % 60)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PixelPlayApp() }
    }
}

fun loadSongs(context: Context): List<Song> {
    val list = mutableListOf<Song>()
    val projection = arrayOf(
        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.ALBUM_ID
    )
    try {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val tI = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val aI = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val dI = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val alI = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            while (c.moveToNext()) {
                val id = c.getLong(idI)
                val dur = c.getLong(dI)
                if (dur < 5000) continue
                list.add(
                    Song(
                        id,
                        c.getString(tI) ?: "Unknown",
                        (c.getString(aI) ?: "Unknown Artist").let { if (it == "<unknown>") "Unknown Artist" else it },
                        dur,
                        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                        c.getLong(alI)
                    )
                )
            }
        }
    } catch (e: Exception) { /* permission missing */ }
    return list
}

fun loadVideos(context: Context): List<VideoItem> {
    val list = mutableListOf<VideoItem>()
    val projection = arrayOf(
        MediaStore.Video.Media._ID, MediaStore.Video.Media.TITLE, MediaStore.Video.Media.DURATION
    )
    try {
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val tI = c.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
            val dI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            while (c.moveToNext()) {
                val id = c.getLong(idI)
                list.add(
                    VideoItem(
                        id, c.getString(tI) ?: "Video", c.getLong(dI),
                        ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    )
                )
            }
        }
    } catch (e: Exception) { /* permission missing */ }
    return list
}

fun loadArt(context: Context, song: Song, sizePx: Int = 400): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(song.uri, Size(sizePx, sizePx), null)
        } else {
            val artUri = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), song.albumId)
            context.contentResolver.openInputStream(artUri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
        }
    } catch (e: Exception) { null }
}

fun loadVideoThumb(context: Context, video: VideoItem): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(video.uri, Size(400, 240), null)
        } else null
    } catch (e: Exception) { null }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(Glass)
            .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
            .padding(18.dp),
        content = content
    )
}

@Composable
fun ArtImage(song: Song?, modifier: Modifier) {
    val context = LocalContext.current
    var bitmap by remember(song?.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(song?.id) {
        bitmap = if (song == null) null else withContext(Dispatchers.IO) { loadArt(context, song) }
    }
    Box(
        modifier.clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFB3122A), Color(0xFF4A0510)))),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(56.dp))
        }
    }
}

@Composable
fun PixelPlayApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) } // 0 home 1 songs 2 videos 3 favorites
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var hasPermission by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }
    var playingVideo by remember { mutableStateOf<VideoItem?>(null) }

    val prefs = remember { context.getSharedPreferences("pixelplay", Context.MODE_PRIVATE) }
    var favorites by remember {
        mutableStateOf(prefs.getStringSet("favorites", emptySet())?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet())
    }
    fun toggleFavorite(id: Long) {
        favorites = if (id in favorites) favorites - id else favorites + id
        prefs.edit().putStringSet("favorites", favorites.map { it.toString() }.toSet()).apply()
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var currentSong by remember { mutableStateOf<Song?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableStateOf(Player.REPEAT_MODE_OFF) }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future: ListenableFuture<MediaController> = MediaController.Builder(context, token).buildAsync()
        future.addListener({ try { controller = future.get() } catch (e: Exception) { } }, ContextCompat.getMainExecutor(context))
        onDispose { MediaController.releaseFuture(future) }
    }

    LaunchedEffect(controller) {
        while (true) {
            controller?.let { c ->
                isPlaying = c.isPlaying
                positionMs = c.currentPosition.coerceAtLeast(0)
                durationMs = c.duration.coerceAtLeast(0)
                shuffle = c.shuffleModeEnabled
                repeatMode = c.repeatMode
                val mid = c.currentMediaItem?.mediaId?.toLongOrNull()
                if (mid != null && mid != currentSong?.id) {
                    songs.firstOrNull { it.id == mid }?.let { currentSong = it }
                }
            }
            delay(400)
        }
    }

    fun refresh() {
        scope.launch {
            val s = withContext(Dispatchers.IO) { loadSongs(context) }
            val v = withContext(Dispatchers.IO) { loadVideos(context) }
            songs = s; videos = v
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermission = result.values.any { it }
        refresh()
    }

    LaunchedEffect(Unit) {
        val perms = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        hasPermission = perms.any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT >= 33) {
            permissionLauncher.launch(perms + Manifest.permission.POST_NOTIFICATIONS)
        } else if (!hasPermission) {
            permissionLauncher.launch(perms)
        } else refresh()
    }

    fun playSong(song: Song, queue: List<Song>) {
        val c = controller ?: return
        val items = queue.map { s ->
            MediaItem.Builder()
                .setMediaId(s.id.toString())
                .setUri(s.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(s.title)
                        .setArtist(s.artist)
                        .setArtworkUri(ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), s.albumId))
                        .build()
                ).build()
        }
        val index = queue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        c.setMediaItems(items, index, 0)
        c.prepare()
        c.play()
        currentSong = song
    }

    val filtered = remember(songs, query) {
        if (query.isBlank()) songs
        else songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
    }
    val favoriteSongs = remember(songs, favorites) { songs.filter { it.id in favorites } }

    MaterialTheme(colorScheme = darkColorScheme(primary = BrightRed, background = DeepRed, surface = DeepRed)) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF3D040C), MidRed, Color(0xFF160105)))
            )
        ) {
            // soft glow blobs behind glass
            Box(Modifier.size(340.dp).offset(x = 160.dp, y = (-90).dp).clip(CircleShape)
                .background(Color(0xFFFF2445).copy(alpha = 0.35f)).blur(70.dp))
            Box(Modifier.size(300.dp).offset(x = (-110).dp, y = 520.dp).clip(CircleShape)
                .background(Color(0xFFFF7A3D).copy(alpha = 0.22f)).blur(80.dp))

            when {
                playingVideo != null -> VideoPlayerScreen(playingVideo!!) { playingVideo = null }
                showPlayer && currentSong != null -> PlayerScreen(
                    song = currentSong!!,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = if (durationMs > 0) durationMs else currentSong!!.durationMs,
                    shuffle = shuffle,
                    repeatMode = repeatMode,
                    isFavorite = currentSong!!.id in favorites,
                    onBack = { showPlayer = false },
                    onTogglePlay = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                    onNext = { controller?.seekToNextMediaItem() },
                    onPrev = { controller?.seekToPreviousMediaItem() },
                    onSeek = { controller?.seekTo(it) },
                    onShuffle = { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                    onRepeat = {
                        controller?.let {
                            it.repeatMode = when (it.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                        }
                    },
                    onFavorite = { toggleFavorite(currentSong!!.id) }
                )
                else -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (tab) {
                            0 -> HomeScreen(
                                songs = songs, favoriteCount = favoriteSongs.size,
                                hasPermission = hasPermission,
                                onRequestPermission = {
                                    val perms = if (Build.VERSION.SDK_INT >= 33)
                                        arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
                                    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                                    permissionLauncher.launch(perms)
                                },
                                onPlay = { playSong(it, songs) },
                                onOpenSongs = { tab = 1 },
                                onOpenFavorites = { tab = 3 }
                            )
                            1 -> SongListScreen(
                                title = "Songs", songs = filtered, query = query,
                                onQuery = { query = it },
                                currentId = currentSong?.id, favorites = favorites,
                                onPlay = { playSong(it, filtered) },
                                onFavorite = { toggleFavorite(it) }
                            )
                            2 -> VideoListScreen(videos = videos, onPlay = {
                                controller?.pause(); playingVideo = it
                            })
                            else -> SongListScreen(
                                title = "Favorites", songs = favoriteSongs, query = query,
                                onQuery = { query = it },
                                currentId = currentSong?.id, favorites = favorites,
                                onPlay = { playSong(it, favoriteSongs) },
                                onFavorite = { toggleFavorite(it) }
                            )
                        }
                    }
                    if (currentSong != null) {
                        MiniPlayer(
                            song = currentSong!!, isPlaying = isPlaying,
                            onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                            onOpen = { showPlayer = true }
                        )
                    }
                    BottomGlassNav(
                        tab = tab,
                        isPlaying = isPlaying,
                        onTab = { tab = it },
                        onCenter = {
                            if (currentSong != null) showPlayer = true
                            else if (songs.isNotEmpty()) { playSong(songs.first(), songs); showPlayer = true }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun BottomGlassNav(tab: Int, isPlaying: Boolean, onTab: (Int) -> Unit, onCenter: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)
            .clip(RoundedCornerShape(36.dp)).background(Color(0xFF2A0208).copy(alpha = 0.72f))
            .border(1.dp, GlassBorder, RoundedCornerShape(36.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavIcon(Icons.Filled.Home, tab == 0) { onTab(0) }
        NavIcon(Icons.Filled.LibraryMusic, tab == 1) { onTab(1) }
        Box(
            Modifier.size(54.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFFF3B4E), Color(0xFF9E0B1E))))
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                .clickable { onCenter() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
                contentDescription = "Player", tint = Color.White, modifier = Modifier.size(28.dp)
            )
        }
        NavIcon(Icons.Filled.Movie, tab == 2) { onTab(2) }
        NavIcon(Icons.Filled.Favorite, tab == 3) { onTab(3) }
    }
}

@Composable
fun NavIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) Color.White else Color.White.copy(alpha = 0.55f))
    }
}

@Composable
fun MiniPlayer(song: Song, isPlaying: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp)
            .clip(RoundedCornerShape(26.dp)).background(Glass)
            .border(1.dp, GlassBorder, RoundedCornerShape(26.dp))
            .clickable { onOpen() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtImage(song, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onToggle) {
            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = "Play/Pause", tint = Color.White)
        }
    }
}

@Composable
fun HomeScreen(
    songs: List<Song>, favoriteCount: Int, hasPermission: Boolean,
    onRequestPermission: () -> Unit, onPlay: (Song) -> Unit,
    onOpenSongs: () -> Unit, onOpenFavorites: () -> Unit
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(BrightRed), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Hello AZAD", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Pixel Play", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(26.dp))
            Text(
                "Your Music,\nYour Phone",
                color = Color.White, fontFamily = FontFamily.Serif,
                fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold
            )
        }
        if (!hasPermission) {
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("গান দেখতে permission লাগবে", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("ফোনের audio আর video file পড়ার অনুমতি দিলে সব গান এখানে আসবে।", color = Color.White.copy(alpha = 0.75f))
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onRequestPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = BrightRed),
                        shape = RoundedCornerShape(24.dp)
                    ) { Text("Permission দাও", color = Color.White) }
                }
            }
        } else if (songs.isEmpty()) {
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("কোনো গান পাওয়া যায়নি", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("গান download করে ফোনের storage-এ রাখো, তারপর app আবার খোলো।", color = Color.White.copy(alpha = 0.75f))
                }
            }
        } else {
            val featured = songs.first()
            item {
                Box(
                    Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(34.dp))
                        .border(1.dp, GlassBorder, RoundedCornerShape(34.dp))
                        .clickable { onPlay(featured) }
                ) {
                    ArtImage(featured, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF2A0208).copy(alpha = 0.85f)))))
                    Column(Modifier.align(Alignment.BottomStart).padding(22.dp)) {
                        Text("Featured", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                        Text(featured.title, color = Color.White, fontFamily = FontFamily.Serif, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(featured.artist, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(20.dp).size(56.dp).clip(CircleShape)
                            .background(BrightRed), contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(30.dp)) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    GlassCard(Modifier.weight(1f).clickable { onOpenSongs() }) {
                        Icon(Icons.Filled.LibraryMusic, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.height(26.dp))
                        Text("All Songs", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("${songs.size}", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(28.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFFF8A3D), Color(0xFFD63A12))))
                            .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
                            .clickable { onOpenFavorites() }.padding(18.dp)
                    ) {
                        Column {
                            Icon(Icons.Filled.Favorite, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.height(26.dp))
                            Text("Favorites", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("$favoriteCount", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item {
                Text("সব গান", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            items(songs.take(12), key = { it.id }) { song ->
                SongRow(song, false, false, onClick = { onPlay(song) }, onFavorite = {})
            }
        }
    }
}

@Composable
fun SongRow(song: Song, isCurrent: Boolean, isFavorite: Boolean, onClick: () -> Unit, onFavorite: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(if (isCurrent) Color.White.copy(alpha = 0.16f) else Glass)
            .border(1.dp, GlassBorder, RoundedCornerShape(24.dp))
            .clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtImage(song, Modifier.size(54.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${song.artist}  •  ${fmt(song.durationMs)}", color = Color.White.copy(alpha = 0.62f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onFavorite) {
            Icon(
                if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = "Favorite",
                tint = if (isFavorite) BrightRed else Color.White.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
fun SongListScreen(
    title: String, songs: List<Song>, query: String, onQuery: (String) -> Unit,
    currentId: Long?, favorites: Set<Long>, onPlay: (Song) -> Unit, onFavorite: (Long) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
        Spacer(Modifier.height(28.dp))
        Text(title, color = Color.White, fontFamily = FontFamily.Serif, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text("${songs.size} songs", color = Color.White.copy(alpha = 0.65f))
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = query, onValueChange = onQuery,
            placeholder = { Text("গান খোঁজো…", color = Color.White.copy(alpha = 0.5f)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.7f)) },
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = GlassBorder, unfocusedBorderColor = GlassBorder,
                focusedContainerColor = Glass, unfocusedContainerColor = Glass,
                cursorColor = BrightRed
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        if (songs.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("এখানে এখনো গান নাই", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                items(songs, key = { it.id }) { song ->
                    SongRow(song, song.id == currentId, song.id in favorites,
                        onClick = { onPlay(song) }, onFavorite = { onFavorite(song.id) })
                }
            }
        }
    }
}

@Composable
fun VideoListScreen(videos: List<VideoItem>, onPlay: (VideoItem) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
        Spacer(Modifier.height(28.dp))
        Text("Videos", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text("${videos.size} videos", color = Color.White.copy(alpha = 0.65f))
        Spacer(Modifier.height(16.dp))
        if (videos.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("কোনো video পাওয়া যায়নি", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("ফোনের storage-এ video থাকলে এখানে আসবে।", color = Color.White.copy(alpha = 0.75f))
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                items(videos, key = { it.id }) { video ->
                    var thumb by remember(video.id) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(video.id) {
                        thumb = withContext(Dispatchers.IO) { loadVideoThumb(context, video) }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(28.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFB3122A), Color(0xFF3D040C))))
                            .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
                            .clickable { onPlay(video) }
                    ) {
                        thumb?.let {
                            Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF160105).copy(alpha = 0.88f)))))
                        Box(Modifier.align(Alignment.Center).size(58.dp).clip(CircleShape).background(BrightRed.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Play video", tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                            Text(video.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmt(video.durationMs), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VideoPlayerScreen(video: VideoItem, onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(video.uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(video.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(26.dp))
                .background(Color.Black).border(1.dp, GlassBorder, RoundedCornerShape(26.dp))
        ) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = true } },
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.height(16.dp))
        Text("ফোন ঘোরালে video বড় হয়ে যাবে।", color = Color.White.copy(alpha = 0.7f))
    }
}

@Composable
fun PlayerScreen(
    song: Song, isPlaying: Boolean, positionMs: Long, durationMs: Long,
    shuffle: Boolean, repeatMode: Int, isFavorite: Boolean,
    onBack: () -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit,
    onSeek: (Long) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onFavorite: () -> Unit
) {
    val context = LocalContext.current
    var synced by remember(song.id) { mutableStateOf<List<LyricLine>>(emptyList()) }
    var plain by remember(song.id) { mutableStateOf<String?>(null) }
    var lyricsLoading by remember(song.id) { mutableStateOf(true) }
    var showLyrics by remember { mutableStateOf(true) }

    LaunchedEffect(song.id) {
        lyricsLoading = true
        val result = withContext(Dispatchers.IO) {
            LyricsRepository.fetch(context, song.artist, song.title, song.durationMs / 1000)
        }
        synced = result.first
        plain = result.second
        lyricsLoading = false
    }

    val currentLine = remember(synced, positionMs) {
        synced.indexOfLast { it.timeMs <= positionMs }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(currentLine) {
        if (currentLine >= 0 && synced.isNotEmpty()) {
            listState.animateScrollToItem(currentLine)
        }
    }

    var seekValue by remember(song.id) { mutableStateOf<Float?>(null) }
    val shownPosition = seekValue?.toLong() ?: positionMs

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(Glass)
                    .border(1.dp, GlassBorder, CircleShape).clickable { onBack() },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Back", tint = Color.White)
                }
                Spacer(Modifier.width(14.dp))
                Text("Now Playing", color = Color.White.copy(alpha = 0.85f), fontFamily = FontFamily.Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onFavorite) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) BrightRed else Color.White
                    )
                }
            }
        }
        item {
            Box(
                Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(36.dp))
                    .border(1.dp, GlassBorder, RoundedCornerShape(36.dp))
            ) {
                ArtImage(song, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF2A0208).copy(alpha = 0.55f)))))
            }
        }
        item {
            Text(song.title, color = Color.White, fontFamily = FontFamily.Serif, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Slider(
                    value = shownPosition.toFloat(),
                    onValueChange = { seekValue = it },
                    onValueChangeFinished = {
                        seekValue?.let { onSeek(it.toLong()) }
                        seekValue = null
                    },
                    valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = BrightRed,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmt(shownPosition), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                    Text(fmt(durationMs), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onShuffle) {
                        Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle",
                            tint = if (shuffle) BrightRed else Color.White.copy(alpha = 0.65f))
                    }
                    IconButton(onClick = onPrev, modifier = Modifier.size(54.dp)) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    Box(
                        Modifier.size(72.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFFFF3B4E), Color(0xFF9E0B1E))))
                            .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                            .clickable { onTogglePlay() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(38.dp)
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(54.dp)) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    IconButton(onClick = onRepeat) {
                        Icon(
                            if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeatMode != Player.REPEAT_MODE_OFF) BrightRed else Color.White.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lyrics", color = Color.White, fontFamily = FontFamily.Serif, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showLyrics = !showLyrics }) {
                    Text(if (showLyrics) "লুকাও" else "দেখাও", color = Color.White.copy(alpha = 0.85f))
                }
            }
        }
        if (showLyrics) {
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    when {
                        lyricsLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = BrightRed, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Text("Lyrics খুঁজছি…", color = Color.White.copy(alpha = 0.85f))
                        }
                        synced.isNotEmpty() -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.height(300.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(vertical = 110.dp)
                            ) {
                                items(synced.size) { index ->
                                    val active = index == currentLine
                                    Text(
                                        synced[index].text,
                                        color = if (active) Color.White else Color.White.copy(alpha = 0.45f),
                                        fontSize = if (active) 21.sp else 17.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        lineHeight = 28.sp,
                                        modifier = Modifier.clickable { onSeek(synced[index].timeMs) }
                                    )
                                }
                            }
                        }
                        !plain.isNullOrBlank() -> Text(
                            plain!!, color = Color.White.copy(alpha = 0.88f),
                            fontSize = 17.sp, lineHeight = 27.sp
                        )
                        else -> Text(
                            "Lyrics পাওয়া যায়নি",
                            color = Color.White.copy(alpha = 0.8f),
                            fontFamily = FontFamily.Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
