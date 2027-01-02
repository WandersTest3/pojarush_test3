package com.wanderstest3.pojarush.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import java.io.File

@Composable
fun WallpaperBackground() {
    val context = LocalContext.current
    val settings = remember { ControlSettings(context) }
    val version = WallpaperState.version
    val path = remember(version) { settings.wallpaper }
    val dim = remember(version) { settings.wallpaperDim }
    val music = com.wanderstest3.pojarush.music.MusicPlayer.of(context).playing
    val volume = remember(version, music) { if (music) 0f else settings.wallpaperVolume }
    val found = remember(path, version) { File(path).takeIf { path.isNotEmpty() && it.isFile } }
    val file = found ?: return
    val stamp = file.lastModified()
    val media = Modifier.fillMaxSize()
    Box(Modifier.fillMaxSize()) {
        if (ControlLayouts.isVideo(file.name)) {
            androidx.compose.runtime.key(file.absolutePath, stamp) {
                AndroidView(
                    factory = { WallpaperVideoView(it, file, volume) },
                    update = { it.setVolume(volume) },
                    modifier = media,
                    onRelease = { it.release() }
                )
            }
        } else {
            androidx.compose.runtime.key(file.absolutePath, stamp) {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageDrawable(loadDrawable(ctx, file))
                        }
                    },
                    modifier = media,
                    onRelease = { com.wanderstest3.pojarush.Pictures.move(it.drawable, false) }
                )
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    }
}

private fun loadDrawable(context: Context, file: File): Drawable? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(file)
        ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            val limit = 2560
            if (longest > limit) decoder.setTargetSampleSize((longest + limit - 1) / limit)
        }.also { com.wanderstest3.pojarush.Pictures.move(it, true) }
    } else {
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        BitmapFactory.decodeFile(file.absolutePath, opts)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }
    }
}.getOrNull()

@SuppressLint("ViewConstructor")
private class WallpaperVideoView(context: Context, private val file: File, private var volume: Float) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var videoW = 0
    private var videoH = 0

    init {
        surfaceTextureListener = this
        isOpaque = false
    }

    fun setVolume(v: Float) {
        volume = v
        runCatching { player?.setVolume(v, v) }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        val s = Surface(texture)
        surface = s
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                setDataSource(file.absolutePath)
                setSurface(s)
                isLooping = true
                setVolume(volume, volume)
                setOnVideoSizeChangedListener { _, w, h ->
                    videoW = w
                    videoH = h
                    crop()
                }
                setOnPreparedListener {
                    it.setVolume(volume, volume)
                    it.start()
                }
                setOnErrorListener { _, _, _ -> true }
                prepareAsync()
            }
        }.getOrNull()
    }

    private fun crop() {
        if (videoW <= 0 || videoH <= 0 || width <= 0 || height <= 0) return
        val view = width.toFloat() / height
        val video = videoW.toFloat() / videoH
        val (sx, sy) = if (video > view) video / view to 1f else 1f to view / video
        setTransform(Matrix().apply { setScale(sx, sy, width / 2f, height / 2f) })
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        runCatching {
            val p = player ?: return
            if (visibility == VISIBLE) p.start() else if (p.isPlaying) p.pause()
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = crop()

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    fun release() {
        runCatching { player?.release() }
        player = null
        runCatching { surface?.release() }
        surface = null
    }
}

@Composable
fun ExtrasSettings(settings: ControlSettings) {
    var keep by remember { mutableStateOf(settings.keepAlive) }
    val context = LocalContext.current
    var clean by remember { mutableStateOf(settings.cleanLogs) }
    var junk by remember { mutableStateOf(-1L) }
    var working by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val freed = stringResource(R.string.clean_junk_done, "%s")
    androidx.compose.runtime.LaunchedEffect(Unit) {
        junk = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.wanderstest3.pojarush.horizon.HorizonManager.junkSize(context)
        }
    }
    PojarushCard {
        CardTitle(stringResource(R.string.extras_title))
        SettingSwitch(stringResource(R.string.keep_alive), keep, stringResource(R.string.keep_alive_desc)) {
            settings.keepAlive = it
            keep = it
        }
        SettingSwitch(stringResource(R.string.clean_logs), clean, stringResource(R.string.clean_logs_desc)) {
            settings.cleanLogs = it
            clean = it
            if (it) com.wanderstest3.pojarush.horizon.HorizonManager.pruneLogs()
        }
        Button(
            enabled = !working && junk > 0,
            onClick = {
                working = true
                scope.launch {
                    val removed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.wanderstest3.pojarush.horizon.HorizonManager.clearJunk(context)
                    }
                    junk = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.wanderstest3.pojarush.horizon.HorizonManager.junkSize(context)
                    }
                    working = false
                    Toast.makeText(context, freed.replace("%s", formatBytes(removed)), Toast.LENGTH_LONG).show()
                }
            }
        ) {
            Text(
                if (junk > 0) stringResource(R.string.clean_junk_button, formatBytes(junk))
                else stringResource(R.string.clean_junk_none)
            )
        }
        Hint(stringResource(R.string.clean_junk_desc))
    }
    GameDateCard(settings)
}

@Composable
private fun GameDateCard(settings: ControlSettings) {
    var date by remember { mutableStateOf(settings.gameDate) }
    PojarushCard {
        CardTitle(stringResource(R.string.game_date_title))
        Hint(stringResource(R.string.game_date_desc))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to R.string.game_date_real, "12-25" to R.string.game_date_christmas, "10-31" to R.string.game_date_halloween).forEach { (value, label) ->
                androidx.compose.material3.FilterChip(selected = date == value, onClick = {
                    date = value
                    settings.gameDate = value
                }, label = { Text(stringResource(label)) })
            }
        }
    }
}

@Composable
fun WallpaperOption(settings: ControlSettings) {
    val context = LocalContext.current
    var path by remember { mutableStateOf(settings.wallpaper) }
    var galleryVersion by remember { mutableIntStateOf(0) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ControlLayouts.importWallpaper(context, uri) }
            .onSuccess {
                settings.wallpaper = it.absolutePath
                path = it.absolutePath
                WallpaperState.version++
                galleryVersion++
            }
            .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    ExpandableOption(stringResource(R.string.wallpaper_title), if (path.isEmpty()) stringResource(R.string.wallpaper_none_short) else File(path).nameWithoutExtension) {
        val wallpaperFiles = remember(galleryVersion) { ControlLayouts.history(ControlLayouts.wallpaperDir()) }
        if (wallpaperFiles.isNotEmpty()) {
            HistoryGallery(
                files = wallpaperFiles,
                current = path,
                onSelect = { f ->
                    settings.wallpaper = f.absolutePath
                    path = f.absolutePath
                    WallpaperState.version++
                },
                onDelete = { f ->
                    ControlLayouts.deleteFromHistory(f, settings.wallpaper) {
                        settings.wallpaper = ""
                        path = ""
                        WallpaperState.version++
                    }
                    galleryVersion++
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*", "video/*")) }) { Text(stringResource(R.string.wallpaper_choose)) }
            if (path.isNotEmpty()) {
                OutlinedButton(onClick = {
                    settings.wallpaper = ""
                    path = ""
                    WallpaperState.version++
                }) { Text(stringResource(R.string.wallpaper_remove)) }
            }
        }
        if (path.isNotEmpty()) {
            SettingSlider(stringResource(R.string.wallpaper_dim), settings.wallpaperDim, 0f..0.90f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0.20f) {
                settings.wallpaperDim = it
                WallpaperState.version++
            }
        }
        if (path.isNotEmpty() && ControlLayouts.isVideo(File(path).name) && !com.wanderstest3.pojarush.music.MusicPlayer.of(context).playing) {
            SettingSlider(stringResource(R.string.wallpaper_volume), settings.wallpaperVolume, 0f..1f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0f) {
                settings.wallpaperVolume = it
                WallpaperState.version++
            }
        }
        Hint(stringResource(R.string.wallpaper_hint))
        if (OFFICIAL_WALLPAPERS.any { !File(ControlLayouts.wallpaperDir(), it).isFile }) {
            Text(stringResource(R.string.wallpaper_official), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            OfficialWallpaperDownload(settings) {
                path = settings.wallpaper
                galleryVersion++
            }
        }
    }
}

private val OFFICIAL_WALLPAPERS = listOf("BlackHole-Pojarush-Wallpaper-4K.mp4", "BlackHole-Pojarush-Wallpaper-FullHD.mp4")

@Composable
fun OfficialWallpaperDownload(settings: ControlSettings, onDownloaded: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var downloading by remember { mutableStateOf<String?>(null) }
    var progress by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }

    fun download(url: String, label: String) {
        downloading = label
        progress = 0f
        error = null
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = runCatching {
                val dir = ControlLayouts.wallpaperDir()
                dir.mkdirs()
                val dest = File(dir, url.substringAfterLast('/'))
                val part = File(dir, ".${dest.name}.part")
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 20_000
                conn.readTimeout = 30_000
                conn.connect()
                if (conn.responseCode !in 200..299) throw java.io.IOException("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { inp ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        var read = 0L
                        var shown = 0L
                        var n: Int
                        while (inp.read(buf).also { n = it } != -1) {
                            out.write(buf, 0, n)
                            read += n
                            if (total > 0 && read - shown > 262_144) {
                                shown = read
                                val p = read.toFloat() / total
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { progress = p }
                            }
                        }
                    }
                }
                if (total > 0 && part.length() != total) throw java.io.IOException("Incomplete download")
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                dest
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                result.onSuccess { dest ->
                    settings.wallpaper = dest.absolutePath
                    WallpaperState.version++
                    downloading = null
                    onDownloaded()
                }.onFailure { e ->
                    downloading = null
                    error = e.message
                }
            }
        }
    }

    val dl = downloading
    if (dl != null) {
        Text(dl, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        if (progress > 0f) ProgressBar(progress) else BusyBar()
    } else {
        error?.let { Hint(it) }
        val base = "https://github.com/WandersTest3/Pojarush_Test3/releases/download/Pojarush-Wallpaper/"
        val dir = ControlLayouts.wallpaperDir()
        val options = listOf(
            Triple(OFFICIAL_WALLPAPERS[0], "Black Hole 4K (107 MB)...", R.string.onboarding_wallpaper_4k),
            Triple(OFFICIAL_WALLPAPERS[1], "Black Hole Full HD (33 MB)...", R.string.onboarding_wallpaper_fhd),
        ).filter { !File(dir, it.first).isFile }
        if (options.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (file, label, text) ->
                    Button(onClick = { download(base + file, label) }) { Text(stringResource(text)) }
                }
            }
        }
    }
}

@Composable
fun OnboardingWallpaperStep(onFinished: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ControlSettings(context) }
    PojarushCard {
        CardTitle(stringResource(R.string.onboarding_wallpaper_title))
        Hint(stringResource(R.string.onboarding_wallpaper_body))
        OfficialWallpaperDownload(settings) {
            settings.wallpaperOnboardingDone = true
            onFinished()
        }
        OutlinedButton(onClick = {
            settings.wallpaperOnboardingDone = true
            onFinished()
        }) { Text(stringResource(R.string.onboarding_wallpaper_skip)) }
    }
}
