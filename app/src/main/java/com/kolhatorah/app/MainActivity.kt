package com.kolhatorah.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import java.io.File
import org.json.JSONObject

private val Ink = Color(0xFF0B1018)
private val Panel = Color(0xFF151E2B)
private val Panel2 = Color(0xFF1C2938)
private val Gold = Color(0xFFD6B56D)
private val Muted = Color(0xFF9EADBD)
private val Cream = Color(0xFFF7F1E5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11,16,24)
        window.navigationBarColor = android.graphics.Color.rgb(11,16,24)
        setContent { KolHaravApp() }
    }
}

private data class Rabbi(val name: String, val channelId: String = "", val channelUrl: String = "", val countryCode: String = "") {
    val isNameOnly: Boolean get() = channelId.startsWith("NAME:")
}

/** A rabbi added by name only, without approving any channel. */
private fun nameOnlyRabbi(typedName: String): Rabbi {
    val clean = typedName.trim().replace(Regex("\\s+"), " ")
    val display = if (clean.startsWith("הרב")) clean else "הרב $clean"
    return Rabbi(display, "NAME:" + normalizeHebrew(display), "", "NAME")
}

private fun normalizeHebrew(text: String): String = text
    .replace(Regex("[\u0591-\u05C7]"), "")
    .replace("׳", "'").replace("״", "\"")
    .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
    .replace(Regex("\\s+"), " ").trim().lowercase()

/** True only when every part of the rabbi's name appears in the title or channel. */
private fun matchesRabbiName(title: String, channelName: String, rabbiName: String): Boolean {
    val tokens = normalizeHebrew(rabbiName).split(" ")
        .filter { it.length >= 2 && it != "הרב" && it != "רב" }
    if (tokens.isEmpty()) return false
    val haystack = " " + normalizeHebrew("$title $channelName") + " "
    return tokens.all { token -> haystack.contains(token) }
}

/** Lesson titles must be Hebrew, wherever the channel is based. */
private fun hasHebrewTitle(title: String): Boolean {
    val hebrew = title.count { it in '\u0590'..'\u05FF' }
    val latin = title.count { it in 'a'..'z' || it in 'A'..'Z' }
    return hebrew >= 3 && hebrew >= latin
}
private data class RabbiVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val durationSeconds: Int,
    val thumbnailUrl: String = "",
    val publishedAtMs: Long = 0L,
    val publishedLabel: String = ""
) {
    val durationLabel: String
        get() = if (durationSeconds >= 3600) "%d:%02d:%02d".format(durationSeconds / 3600, (durationSeconds % 3600) / 60, durationSeconds % 60) else "%d:%02d".format(durationSeconds / 60, durationSeconds % 60)
}


/** Newest lesson first; lessons without a known date keep their source order at the end. */
private fun List<RabbiVideo>.sortedNewestFirst(): List<RabbiVideo> =
    withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<RabbiVideo>> { it.value.publishedAtMs }
                .thenBy { it.index }
        )
        .map { it.value }

/** Converts YouTube relative dates such as "לפני 3 ימים" or "2 weeks ago" to epoch millis. */
private fun parsePublishedAtMs(label: String, nowMs: Long = System.currentTimeMillis()): Long {
    val text = label.lowercase().trim()
    if (text.isBlank()) return 0L
    val amount = Regex("""\d+""").find(text)?.value?.toLongOrNull() ?: when {
        "יומיים" in text || "שבועיים" in text || "חודשיים" in text || "שנתיים" in text -> 2L
        else -> 1L
    }
    val unitMs = when {
        "דקה" in text || "דקות" in text || "minute" in text -> 60_000L
        "שעה" in text || "שעות" in text || "hour" in text -> 3_600_000L
        "יום" in text || "ימים" in text || "יומיים" in text || "day" in text -> 86_400_000L
        "שבוע" in text || "week" in text -> 604_800_000L
        "חודש" in text || "month" in text -> 2_592_000_000L
        "שנה" in text || "שנים" in text || "שנתיים" in text || "year" in text -> 31_536_000_000L
        else -> return 0L
    }
    return (nowMs - amount * unitMs).coerceAtLeast(0L)
}

/** Finds a relative publication label anywhere inside a YouTube renderer object. */
private fun findPublishedLabel(value: Any?): String {
    when (value) {
        is JSONObject -> {
            for (key in listOf("publishedTimeText", "publishedTime", "dateText")) {
                val node = value.opt(key)
                val label = when (node) {
                    is JSONObject -> node.optString("simpleText").ifBlank {
                        node.optJSONArray("runs")?.let { runs ->
                            (0 until runs.length()).joinToString("") {
                                runs.optJSONObject(it)?.optString("text").orEmpty()
                            }
                        }.orEmpty()
                    }
                    is String -> node
                    else -> ""
                }.trim()
                if (label.isNotBlank()) return label
            }
            val keys = value.keys()
            while (keys.hasNext()) {
                val found = findPublishedLabel(value.opt(keys.next()))
                if (found.isNotBlank()) return found
            }
        }
        is JSONArray -> for (i in 0 until value.length()) {
            val found = findPublishedLabel(value.opt(i))
            if (found.isNotBlank()) return found
        }
        is String -> {
            val text = value.trim()
            if (("לפני" in text || " ago" in text.lowercase()) && text.length <= 60) return text
        }
    }
    return ""
}

private object LessonCache {
    var key: String = ""
    var videos: List<RabbiVideo> = emptyList()
}

private enum class Tab(val label: String) {
    HOME("ראשי"), ADD("ניהול רבנים"), FAVORITES("מועדפים"), SETTINGS("הגדרות"), PLAYER("נגן")
}

/**
 * One playback session shared by the full player and the inline mini player.
 * Moving between them only moves the video surface; the player itself
 * is never stopped, so going back to the list keeps the lesson playing in
 * its place in the list.
 */
private data class StreamCandidate(
    val url: String,
    val userAgent: String,
    val height: Int = 0,
    // Most lessons now arrive as separate adaptive video and audio
    // streams. Only a few older/short lessons still offer one combined
    // progressive file, which is why only those used to play.
    val audioUrl: String = ""
)

/**
 * Disk cache for lesson media. ExoPlayer downloads far ahead into this
 * cache while playing, so weak reception can recover from already
 * downloaded media instead of stopping after a second. One instance per
 * process, as SimpleCache locks its directory.
 */
@OptIn(UnstableApi::class)
private object LessonMediaCache {
    @Volatile private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.cacheDir, "lesson-media-cache"),
            LeastRecentlyUsedCacheEvictor(512L * 1024L * 1024L),
            StandaloneDatabaseProvider(context)
        ).also { cache = it }
    }
}

@OptIn(UnstableApi::class)
private class LessonPlaybackController {
    var video by mutableStateOf<RabbiVideo?>(null)
    var playlist by mutableStateOf<List<RabbiVideo>>(emptyList())
    var playlistIndex by mutableIntStateOf(0)
    var streamUrl by mutableStateOf("")
    var error by mutableStateOf("")
    var playing by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var positionMs by mutableIntStateOf(0)
    var durationMs by mutableIntStateOf(0)
    var bufferedPositionMs by mutableIntStateOf(0)
    var bufferTargetMs by mutableIntStateOf(0)
    var audioOnly by mutableStateOf(false)
    var chosenQuality by mutableStateOf("אוטומטית")
    var videoAspectRatio by mutableFloatStateOf(16f / 9f)

    private var appContext: Context? = null
    private var candidates: List<StreamCandidate> = emptyList()
    private var candidateIndex = 0
    private var currentVolumePercent = 100
    private var resumeAfterPrepareMs = 0
    private var exoPlayer: ExoPlayer? = null
    private var surface: Surface? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var loadGeneration = 0
    private var prepared = false
    private var candidateAttempts = 0
    private var autoUpgraded = false
    private var prepareStartedAtMs = 0L

    val isActive: Boolean get() = video != null && (loading || streamUrl.isNotBlank() || error.isNotBlank())

    fun attachTexture(texture: SurfaceTexture) {
        if (surfaceTexture === texture && surface != null) return
        surface?.release()
        surfaceTexture = texture
        surface = Surface(texture)
        runCatching { exoPlayer?.setVideoSurface(surface) }
    }

    fun detachTexture(texture: SurfaceTexture) {
        if (surfaceTexture !== texture) return
        runCatching { exoPlayer?.setVideoSurface(null) }
        surface?.release()
        surface = null
        surfaceTexture = null
    }

    fun startLesson(
        context: Context,
        scope: CoroutineScope,
        newPlaylist: List<RabbiVideo>,
        newVideo: RabbiVideo,
        defaultAudioOnly: Boolean,
        defaultQuality: String,
        volumePercent: Int
    ) {
        appContext = context.applicationContext
        if (video?.id == newVideo.id && isActive) {
            playlist = newPlaylist
            playlistIndex = newPlaylist.indexOfFirst { it.id == newVideo.id }.coerceAtLeast(0)
            return
        }
        playlist = newPlaylist
        playlistIndex = newPlaylist.indexOfFirst { it.id == newVideo.id }.coerceAtLeast(0)
        video = playlist.getOrNull(playlistIndex) ?: newVideo
        audioOnly = defaultAudioOnly
        chosenQuality = defaultQuality
        load(scope, volumePercent, resumeMs = 0)
    }

    fun selectLesson(scope: CoroutineScope, index: Int, volumePercent: Int) {
        val next = playlist.getOrNull(index) ?: return
        playlistIndex = index
        video = next
        load(scope, volumePercent, resumeMs = 0)
    }

    fun reload(scope: CoroutineScope, volumePercent: Int) {
        val resume = if (prepared) {
            runCatching { exoPlayer?.currentPosition?.toInt() }.getOrNull() ?: positionMs
        } else positionMs
        load(scope, volumePercent, resumeMs = resume)
    }

    private fun load(scope: CoroutineScope, volumePercent: Int, resumeMs: Int) {
        val current = video ?: return
        val generation = ++loadGeneration
        currentVolumePercent = volumePercent
        resumeAfterPrepareMs = resumeMs
        candidates = emptyList()
        candidateIndex = 0
        loading = true
        error = ""
        streamUrl = ""
        playing = false
        prepared = false
        candidateAttempts = 0
        autoUpgraded = false
        positionMs = resumeMs
        durationMs = 0
        bufferedPositionMs = resumeMs
        bufferTargetMs = bufferForPlaybackMs()
        videoAspectRatio = 16f / 9f
        runCatching { exoPlayer?.stop() }
        runCatching { exoPlayer?.clearMediaItems() }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchDirectStreamCandidates(current.id, chosenQuality, audioOnly) }
            }
            if (generation != loadGeneration) return@launch
            result.fold(
                onSuccess = { found ->
                    candidates = found
                    candidateIndex = 0
                    prepareCandidate(0)
                },
                onFailure = {
                    loading = false
                    error = friendlyConnectionError(it)
                }
            )
        }
    }

    /**
     * YouTube-style start: begin within seconds on a light stream,
     * then keep downloading far ahead in the background and (in
     * automatic quality) step up once the buffer proves the
     * connection can carry more. Waiting for 30-45 seconds of media
     * before starting made long lessons never start on weak
     * reception, while short ones eventually did.
     */
    private fun bufferForPlaybackMs(): Int = when {
        audioOnly -> 2_000
        chosenQuality == "גבוהה" -> 3_500
        else -> 2_500
    }

    private fun buildLoadControl(): DefaultLoadControl {
        // Small start/rebuffer cushions for a fast start, but a very
        // large max buffer so downloading races far ahead in the
        // background into the disk cache while the lesson plays.
        val (minBufferMs, maxBufferMs, afterRebufferMs) = when {
            audioOnly || chosenQuality == "נמוכה" -> Triple(60_000, 1_800_000, 5_000)
            chosenQuality == "גבוהה" -> Triple(45_000, 900_000, 8_000)
            else -> Triple(60_000, 1_200_000, 6_000)
        }
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                minBufferMs,
                maxBufferMs,
                bufferForPlaybackMs(),
                afterRebufferMs
            )
            // Download as far ahead as the time window allows, into the
            // disk cache, instead of stopping at a small byte target.
            .setTargetBufferBytes(256 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(60_000, true)
            .build()
    }

    private fun prepareCandidate(index: Int, attempt: Int = 0) {
        candidateAttempts = attempt
        prepared = false
        prepareStartedAtMs = android.os.SystemClock.elapsedRealtime()
        val candidate = candidates.getOrNull(index)
        if (candidate == null) {
            loading = false
            playing = false
            error = "הפעלת השיעור נכשלה. נסה שוב, או בחר איכות נמוכה או אודיו."
            return
        }
        val context = appContext
        if (context == null) {
            loading = false
            playing = false
            error = "הפעלת השיעור נכשלה. נסה שוב."
            return
        }
        candidateIndex = index
        streamUrl = candidate.url
        loading = true
        error = ""
        bufferTargetMs = bufferForPlaybackMs()
        bufferedPositionMs = resumeAfterPrepareMs
        runCatching {
            // A fresh player per candidate/quality so the load-control
            // cushion always matches the chosen quality and mode.
            exoPlayer?.release()
            val player = ExoPlayer.Builder(context)
                .setLoadControl(buildLoadControl())
                .build()
            exoPlayer = player
            player.setAudioAttributes(
                Media3AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            applyVolume(player, currentVolumePercent)
            // HLS renditions can include YouTube auto-dubs with no
            // DEFAULT flag. Prefer the Hebrew main/original track so
            // ExoPlayer never falls back to an English dub.
            runCatching {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguage("he")
                    .setPreferredAudioRoleFlags(C.ROLE_FLAG_MAIN)
                    .build()
            }
            player.setVideoSurface(surface)

            // YouTube's direct media hosts reject many requests that
            // arrive without the same identity headers used to obtain
            // the URL, so the data source sends them on every range
            // request while downloading ahead.
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(candidate.userAgent)
                .setDefaultRequestProperties(
                    mapOf(
                        "Referer" to "https://www.youtube.com/",
                        "Origin" to "https://www.youtube.com",
                        "Accept-Language" to "he-IL,he;q=0.9,en;q=0.8"
                    )
                )
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000)
                .setAllowCrossProtocolRedirects(true)
            val lessonId = video?.id.orEmpty()
            val candidateUri = Uri.parse(candidate.url)
            val itag = candidateUri.getQueryParameter("itag") ?: index.toString()
            // In audio-only mode the candidate itself is the audio
            // track, and original/dubbed tracks share an itag. The
            // xtags value separates them in the cache as well.
            val candidateTrackTag = candidateUri.getQueryParameter("xtags")
                ?.replace(Regex("[^A-Za-z0-9._=-]"), "_") ?: "original"
            val cacheKey = "$lessonId|${if (audioOnly) "audio" else "video"}|$chosenQuality|$itag|$candidateTrackTag"
            val cacheFactory = CacheDataSource.Factory()
                .setCache(LessonMediaCache.get(context))
                .setUpstreamDataSourceFactory(httpFactory)
                .setCacheKeyFactory(CacheKeyFactory { dataSpec ->
                    // Progressive media is one file, so a stable key
                    // reuses downloaded ranges even when the signed URL
                    // changes. HLS has many segment URIs, so each one
                    // keeps its own key under the same lesson.
                    if (dataSpec.uri.toString().contains(".m3u8", ignoreCase = true) ||
                        dataSpec.uri.toString().contains(".ts", ignoreCase = true) ||
                        dataSpec.uri.toString().contains("manifest", ignoreCase = true)
                    ) "$cacheKey|${dataSpec.uri}" else cacheKey
                })
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            val mediaItem = MediaItem.fromUri(candidate.url)
            val videoSource = if (
                candidate.url.contains(".m3u8", ignoreCase = true) ||
                candidate.url.contains("manifest", ignoreCase = true)
            ) {
                HlsMediaSource.Factory(cacheFactory).createMediaSource(mediaItem)
            } else {
                ProgressiveMediaSource.Factory(cacheFactory).createMediaSource(mediaItem)
            }
            // Adaptive lessons carry picture and sound as two files.
            // Merge them in ExoPlayer so every lesson plays, not only
            // the rare ones with a combined progressive file. The
            // audio half gets its own cache key via its itag.
            val mediaSource = if (candidate.audioUrl.isNotBlank()) {
                val audioUri = Uri.parse(candidate.audioUrl)
                val audioItag = audioUri.getQueryParameter("itag") ?: "audio"
                // Original and dubbed tracks share the same itag; the
                // xtags parameter is what tells them apart. Including
                // it prevents a cached English dub from being reused
                // after the original Hebrew track is selected.
                val audioTrackTag = audioUri.getQueryParameter("xtags")
                    ?.replace(Regex("[^A-Za-z0-9._=-]"), "_") ?: "original"
                val audioCacheFactory = CacheDataSource.Factory()
                    .setCache(LessonMediaCache.get(context))
                    .setUpstreamDataSourceFactory(httpFactory)
                    .setCacheKeyFactory(CacheKeyFactory { "$cacheKey|audio|$audioItag|$audioTrackTag" })
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                MergingMediaSource(
                    videoSource,
                    ProgressiveMediaSource.Factory(audioCacheFactory)
                        .createMediaSource(MediaItem.fromUri(candidate.audioUrl))
                )
            } else videoSource

            player.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        val ratio = videoSize.width.toFloat() *
                            videoSize.pixelWidthHeightRatio / videoSize.height.toFloat()
                        if (ratio.isFinite() && ratio > 0f) {
                            videoAspectRatio = ratio.coerceIn(0.25f, 4f)
                        }
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> loading = true
                        Player.STATE_READY -> {
                            prepared = true
                            loading = false
                            if (player.duration > 0) durationMs = player.duration.toInt()
                            bufferedPositionMs = player.bufferedPosition.toInt().coerceAtLeast(0)
                        }
                        Player.STATE_ENDED -> {
                            playing = false
                            loading = false
                        }
                        Player.STATE_IDLE -> Unit
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (isPlaying) {
                        prepared = true
                        loading = false
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Resume from where it stopped, not from the start,
                    // and keep whatever is already in the disk cache.
                    resumeAfterPrepareMs = runCatching { player.currentPosition.toInt() }
                        .getOrNull()?.coerceAtLeast(0) ?: positionMs
                    prepared = false
                    playing = false
                    if (candidateAttempts < 2) {
                        // Weak reception: keep the same stream and try
                        // again patiently. Anything already downloaded
                        // stays in the disk cache for the retry.
                        val delayMs = if (candidateAttempts == 0) 1500L else 3000L
                        loading = true
                        this@LessonPlaybackController.error = ""
                        val retryGeneration = loadGeneration
                        val retryIndex = candidateIndex
                        val retryAttempt = candidateAttempts + 1
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (loading && retryGeneration == loadGeneration && retryIndex == candidateIndex) {
                                prepareCandidate(retryIndex, retryAttempt)
                            }
                        }, delayMs)
                    } else if (candidateIndex + 1 < candidates.size) {
                        prepareCandidate(candidateIndex + 1)
                    } else {
                        loading = false
                        playing = false
                        prepared = false
                        this@LessonPlaybackController.error =
                            "ההפעלה לא התחילה, כנראה בגלל קליטה חלשה או חסימה זמנית. נסה שוב, או בחר איכות נמוכה או אודיו."
                    }
                }
            })

            player.setMediaSource(mediaSource)
            if (resumeAfterPrepareMs > 0) {
                player.seekTo(resumeAfterPrepareMs.toLong())
            }
            // playWhenReady stays true while ExoPlayer first downloads
            // the required cushion; it starts by itself only once
            // bufferForPlaybackMs of media is already on the phone,
            // and keeps downloading ahead in the background up to
            // maxBufferMs while the lesson plays.
            player.playWhenReady = true
            player.prepare()
        }.onFailure {
            prepared = false
            if (candidateIndex + 1 < candidates.size) {
                prepareCandidate(candidateIndex + 1)
            } else {
                loading = false
                playing = false
                error = "הפעלת השיעור נכשלה. נסה שוב, או בחר איכות נמוכה או אודיו."
            }
        }
    }

    fun toggle() {
        val player = exoPlayer ?: return
        runCatching {
            if (player.isPlaying || player.playWhenReady) {
                player.pause()
                playing = false
            } else {
                player.play()
                playing = prepared
                loading = !prepared
            }
        }
    }

    fun seekTo(targetMs: Int) {
        val target = targetMs.coerceAtLeast(0)
        runCatching { exoPlayer?.seekTo(target.toLong()) }
        positionMs = target
    }

    fun seekBy(deltaMs: Int) {
        val current = if (prepared) {
            runCatching { exoPlayer?.currentPosition?.toInt() }.getOrNull() ?: positionMs
        } else positionMs
        seekTo(current + deltaMs)
    }

    fun refreshPosition() {
        val player = exoPlayer ?: return
        runCatching {
            positionMs = player.currentPosition.toInt().coerceAtLeast(0)
            bufferedPositionMs = player.bufferedPosition.toInt().coerceAtLeast(0)
            if (player.duration > 0) durationMs = player.duration.toInt()
            playing = player.isPlaying
            if (player.playbackState == Player.STATE_BUFFERING) loading = true
            if (player.playbackState == Player.STATE_READY) {
                prepared = true
                loading = false
            }
            maybeAutoUpgrade(player)
        }
    }

    /**
     * Automatic quality starts on the lightest stream so playback
     * begins in seconds, then steps up once, YouTube-style, only
     * after the download has raced well ahead of the playhead,
     * which proves the connection can carry the higher quality.
     * The switch resumes at the same position.
     */
    private fun maybeAutoUpgrade(player: ExoPlayer) {
        if (autoUpgraded || audioOnly || chosenQuality != "אוטומטית") return
        if (!player.isPlaying) return
        val currentHeight = candidates.getOrNull(candidateIndex)?.height ?: 0
        if (currentHeight !in 1..240) return
        val bufferedAheadMs = player.bufferedPosition - player.currentPosition
        if (player.currentPosition < 15_000 || bufferedAheadMs < 60_000) return
        val targetIndex = candidates.indexOfFirst { it.height in 241..480 }
        if (targetIndex < 0) return
        autoUpgraded = true
        resumeAfterPrepareMs = player.currentPosition.toInt().coerceAtLeast(0)
        prepareCandidate(targetIndex)
    }

    fun stopAndClear() {
        loadGeneration++
        runCatching { exoPlayer?.stop() }
        runCatching { exoPlayer?.clearMediaItems() }
        video = null
        candidates = emptyList()
        candidateIndex = 0
        playlist = emptyList()
        playlistIndex = 0
        streamUrl = ""
        error = ""
        playing = false
        loading = false
        prepared = false
        positionMs = 0
        durationMs = 0
        bufferedPositionMs = 0
        bufferTargetMs = 0
        videoAspectRatio = 16f / 9f
    }

    fun release() {
        loadGeneration++
        runCatching { exoPlayer?.release() }
        exoPlayer = null
        surface?.release()
        surface = null
        surfaceTexture = null
    }
}

@Composable
private fun PlayerSurface(controller: LessonPlaybackController, modifier: Modifier = Modifier) {
    // Letterbox the real video aspect ratio inside the 16:9 stage.
    // A TextureView filling the stage stretched 4:3, vertical and
    // other non-16:9 lessons; sizing it to fit preserves proportions
    // with black bars instead of distortion.
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val ratio = controller.videoAspectRatio.coerceIn(0.25f, 4f)
        val containerRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 16f / 9f
        val fittedWidth = if (ratio >= containerRatio) maxWidth else maxHeight * ratio
        val fittedHeight = if (ratio >= containerRatio) maxWidth / ratio else maxHeight
        AndroidView(
            modifier = Modifier.size(fittedWidth, fittedHeight),
            factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        controller.attachTexture(texture)
                    }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        controller.detachTexture(texture)
                        return true
                    }
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
                if (isAvailable) surfaceTexture?.let { controller.attachTexture(it) }
            }
        },
            update = { view ->
                if (view.isAvailable) view.surfaceTexture?.let { controller.attachTexture(it) }
            }
        )
    }
}

@Composable
private fun KolHaravApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kol_hatorah", Context.MODE_PRIVATE) }
    var selectedTab by remember { mutableStateOf(Tab.HOME) }
    var approved by remember { mutableStateOf(loadRabbis(prefs)) }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()) }
    var videoQuality by remember { mutableStateOf(prefs.getString("video_quality", "אוטומטית") ?: "אוטומטית") }
    var audioQuality by remember { mutableStateOf(prefs.getString("audio_quality", "אוטומטית") ?: "אוטומטית") }
    var playbackMode by remember { mutableStateOf(prefs.getString("playback_mode", "בחירה בכל סרטון") ?: "בחירה בכל סרטון") }
    var volumePercent by remember { mutableIntStateOf(prefs.getInt("volume_percent", 100).coerceIn(0, 200)) }
    val playback = remember { LessonPlaybackController() }
    val playbackScope = rememberCoroutineScope()
    var playerReturnTab by remember { mutableStateOf(Tab.HOME) }
    DisposableEffect(playback) { onDispose { playback.release() } }
    LaunchedEffect(playback.playing) {
        while (playback.playing) {
            playback.refreshPosition()
            kotlinx.coroutines.delay(500)
        }
    }
    fun openPlaylist(playlist: List<RabbiVideo>, video: RabbiVideo, origin: Tab) {
        playerReturnTab = origin
        playback.startLesson(
            context,
            playbackScope,
            playlist.sortedNewestFirst(),
            video,
            defaultAudioOnly = playbackMode == "אודיו",
            defaultQuality = if (playbackMode == "אודיו") audioQuality else videoQuality,
            volumePercent = volumePercent
        )
        selectedTab = Tab.PLAYER
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold, onPrimary = Ink, secondary = Gold,
            background = Ink, surface = Panel, onSurface = Cream,
            onBackground = Cream, surfaceVariant = Panel2
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
            Scaffold(
                containerColor = Ink,
                bottomBar = {
                    NavigationBar(containerColor = Panel, contentColor = Cream) {
                        Tab.entries.filter { it != Tab.ADD && it != Tab.PLAYER }.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        when (tab) {
                                            Tab.HOME -> Icons.Default.Home
                                            Tab.ADD -> Icons.Default.PersonAdd
                                            Tab.FAVORITES -> Icons.Default.Bookmark
                                            Tab.SETTINGS -> Icons.Default.Settings
                                            Tab.PLAYER -> Icons.Default.PlayArrow
                                        }, contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, fontSize = 11.sp) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Gold, selectedTextColor = Gold,
                                    indicatorColor = Panel2, unselectedIconColor = Muted,
                                    unselectedTextColor = Muted
                                )
                            )
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (selectedTab) {
                        Tab.HOME -> HomeScreen(approved, favorites, onToggleFavorite = { rabbi -> favorites = if (rabbi.channelId in favorites) favorites - rabbi.channelId else favorites + rabbi.channelId; prefs.edit().putStringSet("favorites", favorites).commit() }, onAdd = { selectedTab = Tab.ADD }, onOpenVideo = { playlist, video -> openPlaylist(playlist, video, Tab.HOME) }, playback = playback, onExpandPlayer = { playerReturnTab = Tab.HOME; selectedTab = Tab.PLAYER })
                        Tab.ADD -> AddRabbiScreen(
                            onBack = { selectedTab = Tab.SETTINGS },
                            approved = approved,
                            onApprove = { rabbi ->
                                approved = (approved + rabbi).distinctBy { it.channelId }
                                saveRabbis(prefs, approved)
                            }
                        )
                        Tab.FAVORITES -> FavoritesScreen(
                            approved.filter { favorites.contains(it.channelId) || favorites.contains(it.name) },
                            onOpenVideo = { playlist, video -> openPlaylist(playlist, video, Tab.FAVORITES) },
                            playback = playback,
                            onExpandPlayer = { playerReturnTab = Tab.FAVORITES; selectedTab = Tab.PLAYER }
                        )
                        Tab.PLAYER -> InAppPlayerScreen(
                            playback,
                            videoQuality, audioQuality, volumePercent,
                            onSelectVideo = { index -> playback.selectLesson(playbackScope, index, volumePercent) },
                            onReload = { playback.reload(playbackScope, volumePercent) },
                            onBack = { selectedTab = playerReturnTab }
                        )
                        Tab.SETTINGS -> SettingsScreen(
                            videoQuality, { videoQuality = it; prefs.edit().putString("video_quality", it).apply() },
                            audioQuality, { audioQuality = it; prefs.edit().putString("audio_quality", it).apply() },
                            playbackMode, { playbackMode = it; prefs.edit().putString("playback_mode", it).apply() },
                            approved, onAddRabbi = { selectedTab = Tab.ADD }, volumePercent = volumePercent, onVolumeChange = { volumePercent = it; prefs.edit().putInt("volume_percent", it).apply() }, onRemove = { rabbi ->
                                approved = approved.filterNot { it.channelId == rabbi.channelId }
                                favorites = favorites - rabbi.channelId - rabbi.name
                                saveRabbis(prefs, approved)
                                prefs.edit().putStringSet("favorites", favorites).commit()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    rabbis: List<Rabbi>,
    favorites: Set<String>,
    onToggleFavorite: (Rabbi) -> Unit,
    onAdd: () -> Unit,
    onOpenVideo: (List<RabbiVideo>, RabbiVideo) -> Unit,
    playback: LessonPlaybackController,
    onExpandPlayer: () -> Unit
) {
    var selectedCategory by remember { mutableIntStateOf(-1) }
    val cacheKey = rabbis.joinToString(",") { it.channelId }
    var allVideos by remember {
        mutableStateOf(if (LessonCache.key == cacheKey) LessonCache.videos else emptyList())
    }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun load(force: Boolean = false) {
        if (!force && LessonCache.key == cacheKey && LessonCache.videos.isNotEmpty()) {
            allVideos = LessonCache.videos
            status = "נמצאו ${allVideos.size} שיעורים שמתאימים לשמות הרבנים או לערוצים שאישרת בלבד."
            return
        }
        if (rabbis.isEmpty()) {
            status = "עדיין אין רבנים ברשימה. הוסף שם רב, ורק שיעורים שמתאימים לשם שלו יופיעו כאן."
            return
        }
        loading = true
        status = "טוען שיעורים לפי שמות הרבנים והערוצים שאישרת..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchApprovedRabbiVideos(rabbis) }
            }
            result.fold(
                onSuccess = { all ->
                    allVideos = all
                    LessonCache.key = cacheKey
                    LessonCache.videos = all
                    status = if (all.isEmpty()) "לא נמצאו כרגע שיעורים שמתאימים לשמות הרבנים ברשימה."
                        else "נמצאו ${all.size} שיעורים שמתאימים לשמות הרבנים או לערוצים שאישרת בלבד."
                },
                onFailure = { status = "טעינת השיעורים נכשלה: ${it.message ?: "שגיאת חיבור"}" }
            )
            loading = false
        }
    }

    LaunchedEffect(rabbis.map { it.channelId }) { load() }

    val videos = allVideos.sortedNewestFirst().filter { video ->
        when (selectedCategory) {
            0 -> video.durationSeconds < 180
            1 -> video.durationSeconds >= 180 && video.durationSeconds <= 1200
            2 -> video.durationSeconds > 1200
            else -> true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("קול הרב", color = Cream, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Text("השיעורים שבחרת. במקום אחד.", color = Muted, fontSize = 13.sp)
                }
                Box(Modifier.size(46.dp).clip(CircleShape).background(Panel2), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.AutoStories, null, tint = Gold, modifier = Modifier.size(25.dp))
                }
            }
        }
        item {
            Text("הספרייה שלך", color = Cream, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CategoryCard("כל השיעורים", "מהמאושרים", Icons.Default.LibraryMusic, Modifier.weight(1f), selectedCategory == -1) { selectedCategory = -1 }
                CategoryCard("שיעורים קצרים", "עד 3 דקות", Icons.Default.Bolt, Modifier.weight(1f), selectedCategory == 0) { selectedCategory = 0 }
                CategoryCard("שיעורים בינוניים", "3–20 דקות", Icons.Default.Schedule, Modifier.weight(1f), selectedCategory == 1) { selectedCategory = 1 }
                CategoryCard("שיעורים מלאים", "מעל 20 דקות", Icons.Default.MenuBook, Modifier.weight(1f), selectedCategory == 2) { selectedCategory = 2 }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (selectedCategory) {
                        0 -> "שיעורים קצרים"; 1 -> "שיעורים בינוניים"; 2 -> "שיעורים מלאים"; else -> "כל השיעורים"
                    },
                    color = Cream, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { load(force = true) }, enabled = !loading) {
                    Icon(Icons.Default.Refresh, null, tint = Gold)
                    Text("רענון", color = Gold)
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
            if (status.isNotBlank()) Text(status, color = Muted, fontSize = 12.sp)
            if (!loading && videos.isEmpty() && allVideos.isNotEmpty()) {
                Text("אין שיעורים בקטגוריה הזו לשמות הרבנים ברשימה.", color = Muted, fontSize = 12.sp)
            }
        }
        items(videos, key = { it.id }) { video ->
            VideoCard(video, playback, onExpandPlayer) { onOpenVideo(videos, video) }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("הרבנים שאישרת", color = Cream, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${rabbis.size} רבנים", color = Muted, fontSize = 12.sp)
            }
            if (rabbis.isEmpty()) {
                EmptyState(Icons.Default.PersonSearch, "עדיין לא הוספת רבנים",
                    "הוסף שם רב, למשל הרב דלויה. יוצגו רק שיעורים ששם הרב מופיע בהם, בלי צורך בערוץ.", null, {})
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rabbis.forEach { rabbi ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Person, null, tint = Gold)
                            Spacer(Modifier.width(10.dp))
                            Text(rabbi.name, color = Cream, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onToggleFavorite(rabbi) }) {
                                Icon(
                                    if (rabbi.channelId in favorites) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                    contentDescription = if (rabbi.channelId in favorites) "הסר ממועדפים" else "הוסף למועדפים",
                                    tint = Gold
                                )
                            }
                            Text(if (rabbi.isNameOnly) "לפי שם" else "ערוץ מאושר", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoCard(
    video: RabbiVideo,
    playback: LessonPlaybackController,
    onExpandPlayer: () -> Unit,
    onClick: () -> Unit
) {
    val isCurrent = playback.video?.id == video.id && playback.isActive
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel)
            .clickable { if (isCurrent) onExpandPlayer() else onClick() }
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            if (isCurrent && !playback.audioOnly && playback.streamUrl.isNotBlank()) {
                // Inline mini player: the same playback session continues here,
                // in this lesson's place in the list, with the rest below.
                PlayerSurface(playback, Modifier.fillMaxSize())
            } else {
                LessonThumbnail(video.thumbnailUrl, Modifier.fillMaxSize())
            }
            if (!isCurrent) {
                Box(
                    Modifier.align(Alignment.Center).size(54.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "הפעל שיעור", tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
            if (isCurrent && playback.loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Gold)
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    if (isCurrent && playback.durationMs > 0)
                        "${formatPlaybackTime(playback.positionMs)} / ${formatPlaybackTime(playback.durationMs)}"
                    else video.durationLabel,
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (isCurrent && playback.durationMs > 0) {
            LinearProgressIndicator(
                progress = { (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = Gold,
                trackColor = Panel2
            )
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(video.title, color = Cream, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text(
                if (video.publishedLabel.isBlank()) video.channelName
                else "${video.channelName} · ${video.publishedLabel}",
                color = Muted, fontSize = 12.sp
            )
            if (isCurrent) {
                if (playback.loading && playback.bufferTargetMs > 0) {
                    val bufferedSeconds = ((playback.bufferedPositionMs - playback.positionMs).coerceAtLeast(0) / 1000)
                    Text(
                        "מתחיל תוך שניות ומוריד קדימה ברקע… נטענו $bufferedSeconds שניות",
                        color = Gold, fontSize = 12.sp
                    )
                } else if (playback.bufferedPositionMs > playback.positionMs) {
                    Text(
                        "נטען קדימה עד ${formatPlaybackTime(playback.bufferedPositionMs)}",
                        color = Muted, fontSize = 12.sp
                    )
                }
                if (playback.error.isNotBlank()) {
                    Text(playback.error, color = Color(0xFFE58D83), fontSize = 12.sp)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { playback.toggle() }) {
                            Icon(
                                if (playback.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playback.playing) "השהיה" else "הפעלה",
                                tint = Gold
                            )
                        }
                        Text(
                            if (playback.playing) "מתנגן כאן ברשימה" else "מושהה כאן ברשימה",
                            color = Gold, fontSize = 12.sp
                        )
                    }
                    Row {
                        IconButton(onClick = onExpandPlayer) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "פתח נגן מלא", tint = Gold)
                        }
                        IconButton(onClick = { playback.stopAndClear() }) {
                            Icon(Icons.Default.Close, contentDescription = "סגור נגן", tint = Muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LessonThumbnail(url: String, modifier: Modifier = Modifier) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.setRequestProperty("User-Agent", "KolHaTorah-Android")
                try {
                    if (connection.responseCode in 200..299) {
                        connection.inputStream.use { BitmapFactory.decodeStream(it) }
                    } else null
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = "תמונת השיעור",
            modifier = modifier.background(Color.Black),
            contentScale = ContentScale.Fit
        )
    } else {
        Box(modifier.background(Panel2), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.AutoStories, null, tint = Gold, modifier = Modifier.size(36.dp))
        }
    }
}

@Composable
private fun InAppPlayerScreen(
    playback: LessonPlaybackController,
    videoQuality: String,
    audioQuality: String,
    volumePercent: Int,
    onSelectVideo: (Int) -> Unit,
    onReload: () -> Unit,
    onBack: () -> Unit
) {
    val video = playback.video
    val playlist = playback.playlist
    val playlistIndex = playback.playlistIndex
    var dragTotal by remember(video?.id) { mutableStateOf(0f) }

    // Back minimizes to the list; playback continues inline there.
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "חזרה לרשימה, הניגון ממשיך", tint = Gold)
            }
            Text("נגן קול הרב", color = Cream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        if (video == null) {
            Text("לא נבחר שיעור להפעלה.", color = Muted, modifier = Modifier.padding(20.dp))
            return@Column
        }
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
                .pointerInput(video.id, playlistIndex, playlist.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onDragEnd = {
                            when {
                                dragTotal < -80f && playlistIndex < playlist.lastIndex ->
                                    onSelectVideo(playlistIndex + 1)
                                dragTotal > 80f && playlistIndex > 0 ->
                                    onSelectVideo(playlistIndex - 1)
                            }
                            dragTotal = 0f
                        },
                        onHorizontalDrag = { _, amount -> dragTotal += amount }
                    )
                }
        ) {
            if (!playback.audioOnly && playback.streamUrl.isNotBlank()) {
                PlayerSurface(playback, Modifier.fillMaxSize())
            } else {
                LessonThumbnail(video.thumbnailUrl, Modifier.fillMaxSize())
            }
            if (playback.audioOnly) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(10.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) { Text("אודיו בלבד · איכות ${playback.chosenQuality}", color = Color.White, fontSize = 11.sp) }
            }
            if (playback.loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Gold)
            }
        }
        var scrubPosition by remember(video.id) { mutableStateOf<Float?>(null) }
        val effectiveDurationMs = maxOf(playback.durationMs, video.durationSeconds * 1000)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(video.title, color = Cream, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                if (video.publishedLabel.isBlank()) video.channelName
                else "${video.channelName} · ${video.publishedLabel}",
                color = Muted, fontSize = 14.sp
            )
            if (playback.loading && playback.bufferTargetMs > 0) {
                val bufferedSeconds = ((playback.bufferedPositionMs - playback.positionMs).coerceAtLeast(0) / 1000)
                Text(
                    "מתחיל תוך שניות ומוריד קדימה ברקע… נטענו $bufferedSeconds שניות",
                    color = Gold, fontSize = 14.sp
                )
            } else if (playback.bufferedPositionMs > playback.positionMs) {
                Text(
                    "נטען קדימה עד ${formatPlaybackTime(playback.bufferedPositionMs)} וממשיך להוריד ברקע",
                    color = Muted, fontSize = 13.sp
                )
            }
            if (playback.error.isNotBlank()) {
                Text(playback.error, color = Color(0xFFE58D83), fontSize = 14.sp)
                Button(
                    onClick = onReload,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                ) { Text("נסה שוב", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }

            // Clear bottom control panel: drag line, transport arrows and
            // mode/quality choices are large and separated from the title.
            Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CompositionLocalProvider(
                        LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
                    ) {
                        Column {
                            Slider(
                                value = (scrubPosition ?: playback.positionMs.toFloat())
                                    .coerceIn(0f, effectiveDurationMs.toFloat().coerceAtLeast(1f)),
                                onValueChange = { value -> scrubPosition = value },
                                onValueChangeFinished = {
                                    scrubPosition?.let { playback.seekTo(it.toInt()) }
                                    scrubPosition = null
                                },
                                valueRange = 0f..effectiveDurationMs.toFloat().coerceAtLeast(1f),
                                enabled = effectiveDurationMs > 0,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Gold,
                                    activeTrackColor = Gold,
                                    inactiveTrackColor = Panel2
                                )
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    formatPlaybackTime((scrubPosition ?: playback.positionMs.toFloat()).toInt()),
                                    color = Cream, fontSize = 14.sp, fontWeight = FontWeight.Bold
                                )
                                Text(formatPlaybackTime(effectiveDurationMs), color = Muted, fontSize = 14.sp)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { if (playlistIndex > 0) onSelectVideo(playlistIndex - 1) },
                                enabled = playlistIndex > 0,
                                modifier = Modifier.size(56.dp).clip(CircleShape).background(Panel2)
                            ) {
                                Icon(
                                    Icons.Default.SkipPrevious,
                                    contentDescription = "שיעור קודם",
                                    tint = if (playlistIndex > 0) Gold else Muted,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            IconButton(
                                onClick = { playback.seekBy(-15000) },
                                modifier = Modifier.size(52.dp)
                            ) {
                                Icon(Icons.Default.Replay10, contentDescription = "חזרה 15 שניות", tint = Gold, modifier = Modifier.size(34.dp))
                            }
                            Button(
                                onClick = { playback.toggle() },
                                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink),
                                shape = CircleShape,
                                modifier = Modifier.size(72.dp),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Icon(
                                    if (playback.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playback.playing) "השהיה" else "הפעלה",
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                            IconButton(
                                onClick = { playback.seekBy(15000) },
                                modifier = Modifier.size(52.dp)
                            ) {
                                Icon(Icons.Default.Forward10, contentDescription = "קדימה 15 שניות", tint = Gold, modifier = Modifier.size(34.dp))
                            }
                            IconButton(
                                onClick = { if (playlistIndex < playlist.lastIndex) onSelectVideo(playlistIndex + 1) },
                                enabled = playlistIndex < playlist.lastIndex,
                                modifier = Modifier.size(56.dp).clip(CircleShape).background(Panel2)
                            ) {
                                Icon(
                                    Icons.Default.SkipNext,
                                    contentDescription = "שיעור הבא",
                                    tint = if (playlistIndex < playlist.lastIndex) Gold else Muted,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    }
                    if (playlist.size > 1) {
                        Text(
                            "${playlistIndex + 1} מתוך ${playlist.size}",
                            color = Muted, fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !playback.audioOnly,
                            onClick = {
                                if (playback.audioOnly) {
                                    playback.audioOnly = false
                                    playback.chosenQuality = videoQuality
                                    onReload()
                                }
                            },
                            label = { Text("וידאו", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.weight(1f).height(48.dp)
                        )
                        FilterChip(
                            selected = playback.audioOnly,
                            onClick = {
                                if (!playback.audioOnly) {
                                    playback.audioOnly = true
                                    playback.chosenQuality = audioQuality
                                    onReload()
                                }
                            },
                            label = { Text("אודיו", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.weight(1f).height(48.dp)
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("נמוכה", "רגילה", "אוטומטית", "גבוהה").forEach { quality ->
                            FilterChip(
                                selected = playback.chosenQuality == quality,
                                onClick = {
                                    if (playback.chosenQuality != quality) {
                                        playback.chosenQuality = quality
                                        onReload()
                                    }
                                },
                                label = { Text(quality, fontSize = 14.sp) },
                                modifier = Modifier.weight(1f).height(44.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatPlaybackTime(ms: Int): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return if (totalSeconds >= 3600) {
        "%d:%02d:%02d".format(totalSeconds / 3600, (totalSeconds % 3600) / 60, totalSeconds % 60)
    } else {
        "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    }
}

/**
 * Resolves a direct media stream for one approved lesson so playback
 * happens entirely in the app's own player. No YouTube page, search,
 * recommendations or embedded YouTube interface is ever shown.
 */
@OptIn(UnstableApi::class)
private fun applyVolume(player: ExoPlayer, volumePercent: Int) {
    // ExoPlayer volume is 0..1; above 100% needs a loudness enhancer
    // on the player's audio session, exactly as before.
    val level = (volumePercent / 100f).coerceIn(0f, 1f)
    runCatching { player.volume = level }
    if (volumePercent > 100) {
        runCatching {
            val enhancer = android.media.audiofx.LoudnessEnhancer(player.audioSessionId)
            enhancer.setTargetGain((volumePercent - 100) * 10)
            enhancer.enabled = true
        }
    }
}

/**
 * Ordered playable URLs from one player response. The player tries them in
 * order, so a rejected format falls through to the next instead of failing
 * the whole lesson.
 */

/**
 * YouTube auto-dubbed lessons carry one adaptive audio file per
 * language, all with the same itags. Picking simply the lightest m4a
 * therefore chose whichever dub sorted first, often English.
 * The original track is identified by audioTrack metadata:
 * displayName contains "original" (localized), audioIsDefault marks
 * the default rendition, the id starts with the language code, and
 * the stream URL xtags parameter says acont=dubbed for dubs.
 * Only original/Hebrew audio is ever offered when it can be told
 * apart; dubbed tracks are excluded entirely, not just deprioritized.
 */
private fun audioTrackInfo(format: JSONObject): Triple<String, String, Boolean> {
    val track = format.optJSONObject("audioTrack")
    val displayName = track?.optString("displayName").orEmpty()
    val id = track?.optString("id").orEmpty()
    val isDefault = track?.optBoolean("audioIsDefault", false) ?: false
    return Triple(displayName, id, isDefault)
}

private fun isDubbedAudioFormat(format: JSONObject): Boolean {
    val (displayName, _, _) = audioTrackInfo(format)
    val name = displayName.lowercase()
    val url = format.optString("url").lowercase()
    return name.contains("dubbed") || name.contains("דיבוב") ||
        name.contains("מדובב") || url.contains("acont%3ddubbed") ||
        url.contains("acont=dubbed")
}

private fun isOriginalAudioFormat(format: JSONObject): Boolean {
    val (displayName, _, _) = audioTrackInfo(format)
    val name = displayName.lowercase()
    val url = format.optString("url").lowercase()
    return name.contains("original") || name.contains("מקורי") ||
        name.contains("מקורית") || url.contains("acont%3doriginal") ||
        url.contains("acont=original")
}

private fun isHebrewAudioFormat(format: JSONObject): Boolean {
    val (displayName, id, _) = audioTrackInfo(format)
    val language = id.substringBefore('.').lowercase()
    val name = displayName.lowercase()
    val url = format.optString("url").lowercase()
    return language == "he" || language == "iw" ||
        language.startsWith("he-") || language.startsWith("iw-") ||
        name.contains("עברית") || name.contains("hebrew") ||
        url.contains("lang%3dhe") || url.contains("lang=he") ||
        url.contains("lang%3diw") || url.contains("lang=iw")
}

private fun originalHebrewAudioFormats(audioFormats: List<JSONObject>): List<JSONObject> {
    if (audioFormats.isEmpty()) return audioFormats
    val hasTrackMetadata = audioFormats.any {
        val (displayName, id, _) = audioTrackInfo(it)
        displayName.isNotBlank() || id.isNotBlank() || isDubbedAudioFormat(it)
    }
    if (!hasTrackMetadata) return audioFormats
    // Strongest signal first: the track YouTube itself calls original.
    val original = audioFormats.filter { isOriginalAudioFormat(it) }
    if (original.isNotEmpty()) return original
    // Next: Hebrew language track, never a dubbed one.
    val hebrew = audioFormats.filter { isHebrewAudioFormat(it) && !isDubbedAudioFormat(it) }
    if (hebrew.isNotEmpty()) return hebrew
    // Next: default rendition that is not marked dubbed.
    val defaults = audioFormats.filter {
        audioTrackInfo(it).third && !isDubbedAudioFormat(it)
    }
    if (defaults.isNotEmpty()) return defaults
    // Last resort: anything not marked dubbed. If every track is a
    // dub there is no original to play, so return none rather than
    // silently playing English.
    return audioFormats.filterNot { isDubbedAudioFormat(it) }
}

private fun pickStreamUrls(
    streaming: JSONObject,
    quality: String,
    audioOnly: Boolean
): List<Triple<String, Int, String>> {
    val adaptive = streaming.optJSONArray("adaptiveFormats") ?: JSONArray()
    val adaptiveList = (0 until adaptive.length()).mapNotNull { adaptive.optJSONObject(it) }
        .filter { it.optString("url").isNotBlank() }
    val audioFormats = originalHebrewAudioFormats(
        adaptiveList.filter { it.optString("mimeType").startsWith("audio/") }
    )
    // Media3 reliably plays m4a/AAC; webm/opus is only a last resort.
    val m4a = audioFormats.filter { it.optString("mimeType").contains("audio/mp4") }
        .sortedBy { it.optInt("bitrate") }
    val otherAudio = audioFormats.filterNot { it.optString("mimeType").contains("audio/mp4") }
        .sortedBy { it.optInt("bitrate") }
    if (audioOnly) {
        val ordered = when (quality) {
            "גבוהה" -> m4a.reversed() + otherAudio.reversed()
            else -> m4a + otherAudio
        }
        return ordered.map { Triple(it.optString("url"), 0, "") }
            .filter { it.first.isNotBlank() }.distinctBy { it.first }
    }
    // Pair every adaptive picture stream with the lightest m4a sound
    // stream. This is the normal shape of a lesson today: separate
    // video and audio files and no combined progressive file at all.
    // Searching only for a combined file left most lessons unplayable;
    // only the few lessons that still had one ever started.
    val pairedAudioUrl = (m4a.firstOrNull() ?: otherAudio.firstOrNull())
        ?.optString("url").orEmpty()
    val adaptiveVideo = adaptiveList
        .filter { it.optString("mimeType").startsWith("video/") && pairedAudioUrl.isNotBlank() }
        // Prefer AVC mp4, which every phone decodes in hardware;
        // VP9/AV1 stay as fallbacks after it at the same height.
        .sortedWith(compareBy(
            { it.optInt("height") },
            { if (it.optString("mimeType").contains("video/mp4")) 0 else 1 },
            { it.optInt("bitrate") }
        ))
    val formats = streaming.optJSONArray("formats") ?: JSONArray()
    val progressive = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
        .filter { it.optString("url").isNotBlank() && it.optString("mimeType").contains("video/mp4") }
        .sortedBy { it.optInt("height") }
    val maxHeight = when (quality) {
        "גבוהה" -> 1080
        "נמוכה" -> 240
        "אוטומטית" -> 480
        else -> 360
    }
    // Combined files need no pairing; adaptive files carry their
    // sound stream along. Both compete by height so the lightest
    // usable picture still starts first on weak reception.
    val combined = progressive.map { Triple(it.optString("url"), it.optInt("height"), "") }
    val paired = adaptiveVideo.map {
        Triple(it.optString("url"), it.optInt("height"), pairedAudioUrl)
    }
    val all = (combined + paired)
        .filter { it.first.isNotBlank() && it.second > 0 }
        .distinctBy { it.first }
        .sortedWith(compareBy({ it.second }, { if (it.third.isBlank()) 0 else 1 }))
    val atOrBelow = all.filter { it.second in 1..maxHeight }
    val above = all.filter { it.second > maxHeight }
    val hls = streaming.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
    val ordered = when (quality) {
        "גבוהה" ->
            // HLS last: its renditions include auto-dubs with no
            // DEFAULT flag, while adaptive pairs carry the verified
            // original Hebrew audio selected above.
            atOrBelow.reversed() + above +
                listOfNotNull(hls?.let { Triple(it, 1080, "") })
        "אוטומטית", "נמוכה" ->
            atOrBelow + above + listOfNotNull(hls?.let { Triple(it, 1080, "") })
        else ->
            atOrBelow.reversed() + above + listOfNotNull(hls?.let { Triple(it, 1080, "") })
    }
    return ordered.distinctBy { it.first }
}

/** Visitor id from YouTube's public home page, like a normal browser session. */
private fun fetchVisitorData(): String = runCatching {
    val connection = URL("https://www.youtube.com/?hl=he&gl=IL").openConnection() as HttpURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 12000
    connection.requestMethod = "GET"
    connection.setRequestProperty(
        "User-Agent",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    )
    connection.setRequestProperty("Accept-Language", "he-IL,he;q=0.9,en;q=0.8")
    connection.setRequestProperty("Cookie", "CONSENT=YES+cb.20240101-00-p0.he+FX+1; SOCS=CAI")
    try {
        if (connection.responseCode !in 200..299) return@runCatching ""
        val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        Regex("\"visitorData\":\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1).orEmpty()
    } finally {
        connection.disconnect()
    }
}.getOrDefault("")

private fun fetchDirectStreamCandidates(videoId: String, quality: String = "אוטומטית", audioOnly: Boolean = false): List<StreamCandidate> {
    // Current client identities. The numeric client id headers are required:
    // without them YouTube answers with no streamingData at all, which the
    // app used to surface as "אין נתוני הפעלה".
    data class PlayerClient(val name: String, val id: Int, val version: String, val userAgent: String)
    val clients = listOf(
        // IOS first: in live checks it returned usable adaptive
        // streams for every lesson, while ANDROID_VR was bot-blocked
        // and ANDROID returned formats without URLs.
        PlayerClient("IOS", 5, "20.49.6",
            "com.google.ios.youtube/20.49.6 (iPhone16,2; U; CPU iOS 18_5 like Mac OS X;)"),
        PlayerClient("ANDROID_VR", 28, "1.65.10",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"),
        PlayerClient("TVHTML5_SIMPLY_EMBEDDED_PLAYER", 85, "2.0",
            "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/4.0 Chrome/76.0.3809.146 TV Safari/537.36"),
        PlayerClient("WEB_EMBEDDED_PLAYER", 56, "1.20241201.01.00",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"),
        PlayerClient("MWEB", 2, "2.20241202.07.00",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"),
        PlayerClient("ANDROID", 3, "21.02.35",
            "com.google.android.youtube/21.02.35 (Linux; U; Android 11) gzip"),
        PlayerClient("WEB", 1, "2.20241202.01.00",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
    )
    // A fresh visitor id from YouTube's own public page is what a normal
    // browser session sends. Without it YouTube often answers with the
    // "sign in to confirm you're not a bot" block. This is not account
    // sign-in and does not bypass any account verification.
    var visitorData = fetchVisitorData()
    var lastError: Exception? = null
    var playabilityReason = ""
    val collected = mutableListOf<StreamCandidate>()
    var successfulClients = 0
    for (pass in 1..2) {
    if (pass == 2) {
        // Bot block on every client: wait briefly and retry once with a
        // fresh visitor id, exactly like reloading the page would.
        Thread.sleep(2500)
        visitorData = fetchVisitorData()
    }
    for (clientSpec in clients) {
        try {
            val client = JSONObject()
                .put("clientName", clientSpec.name)
                .put("clientVersion", clientSpec.version)
                .put("hl", "he")
                .put("gl", "IL")
            if (visitorData.isNotBlank()) client.put("visitorData", visitorData)
            when (clientSpec.name) {
                "ANDROID" -> client.put("androidSdkVersion", 30)
                "ANDROID_VR" -> {
                    client.put("deviceMake", "Oculus")
                    client.put("deviceModel", "Quest 3")
                    client.put("androidSdkVersion", 32)
                    client.put("osName", "Android")
                    client.put("osVersion", "12L")
                }
                "IOS" -> {
                    client.put("deviceMake", "Apple")
                    client.put("deviceModel", "iPhone16,2")
                    client.put("osName", "iOS")
                    client.put("osVersion", "18.5")
                }
            }
            val body = JSONObject()
                .put("context", JSONObject()
                    .put("client", client)
                    .put("user", JSONObject().put("lockedSafetyMode", false))
                    .put("request", JSONObject().put("useSsl", true)))
                .put("videoId", videoId)
                .put("racyCheckOk", true)
                .put("contentCheckOk", true)
                .put("playbackContext", JSONObject().put("contentPlaybackContext",
                    JSONObject().put("html5Preference", "HTML5_PREF_WANTS")
                        .put("referer", "https://www.youtube.com/watch?v=$videoId")))
                .toString()
            val connection = URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .openConnection() as HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", clientSpec.userAgent)
            connection.setRequestProperty("X-YouTube-Client-Name", clientSpec.id.toString())
            connection.setRequestProperty("X-YouTube-Client-Version", clientSpec.version)
            if (visitorData.isNotBlank()) {
                connection.setRequestProperty("X-Goog-Visitor-Id", visitorData)
            }
            connection.setRequestProperty("Origin", "https://www.youtube.com")
            connection.setRequestProperty("Referer", "https://www.youtube.com/watch?v=$videoId")
            val response = try {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                text
            } finally {
                connection.disconnect()
            }
            val playerResponse = JSONObject(response)
            val playability = playerResponse.optJSONObject("playabilityStatus")
            val status = playability?.optString("status").orEmpty()
            if (status.isNotBlank() && status != "OK") {
                playabilityReason = playability?.optString("reason").orEmpty()
                    .ifBlank { status }
            }
            val streaming = playerResponse.optJSONObject("streamingData")
            if (streaming != null) {
                val urls = pickStreamUrls(streaming, quality, audioOnly)
                if (urls.isNotEmpty()) {
                    successfulClients++
                    urls.forEach { (url, height, audioUrl) ->
                        if (collected.none { it.url == url }) {
                            collected += StreamCandidate(url, clientSpec.userAgent, height, audioUrl)
                        }
                    }
                    // Start as soon as one client gave a usable set of
                    // formats; waiting for a second identity only delays
                    // the first frame on weak reception. Extra clients
                    // are consulted only when the first gave too little.
                    if (collected.size >= 3) return collected
                    if (successfulClients >= 2) return collected
                }
            }
            // No usable stream from this client: try the next identity
            // instead of failing the whole lesson.
            lastError = IllegalStateException(
                if (playabilityReason.isNotBlank()) "אין נתוני הפעלה: $playabilityReason"
                else "אין נתוני הפעלה"
            )
        } catch (error: Exception) {
            lastError = error
        }
    }
    if (collected.isNotEmpty()) return collected
    val botBlocked = playabilityReason.contains("Sign in", true) ||
        playabilityReason.contains("bot", true)
    if (!botBlocked) break
    }
    // Last resort: the public watch page embeds a player response.
    try {
        val page = readYouTubePage(URL("https://www.youtube.com/watch?v=$videoId&hl=he&gl=IL"))
        val embedded = extractJsonAfterMarker(page, "ytInitialPlayerResponse")
        val streaming = embedded?.optJSONObject("streamingData")
        if (streaming != null) {
            val urls = pickStreamUrls(streaming, quality, audioOnly)
            if (urls.isNotEmpty()) {
                return urls.map { (url, height, audioUrl) ->
                    StreamCandidate(
                        url,
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                        height,
                        audioUrl
                    )
                }
            }
        }
        val reason = embedded?.optJSONObject("playabilityStatus")?.optString("reason").orEmpty()
        if (reason.isNotBlank()) playabilityReason = reason
    } catch (error: Exception) {
        if (lastError == null) lastError = error
    }
    throw IllegalStateException(
        when {
            playabilityReason.contains("Sign in", true) || playabilityReason.contains("bot", true) ->
                "יוטיוב ביקש אימות נגד בוטים וחסם זמנית את ההפעלה מהמכשיר. ניסינו כמה דרכי חיבור חוקיות. זו לא בעיית קליטה ולא צריך להיכנס לחשבון, נסה שוב בעוד כמה דקות או ברשת אחרת."
            playabilityReason.isNotBlank() ->
                "השיעור לא זמין להפעלה כרגע. נסה שוב בעוד כמה דקות או בחר שיעור אחר."
            else -> lastError?.message?.takeIf { it.isNotBlank() }
                ?: "טעינת השיעור נכשלה. נסה שוב."
        }
    )
}

@Composable
private fun CategoryCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit = {}
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) Panel2 else Panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(20.dp))
        Text(title, color = Cream, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
        Text(subtitle, color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddRabbiScreen(
    onBack: () -> Unit,
    approved: List<Rabbi>,
    onApprove: (Rabbi) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Rabbi>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("אפשר להוסיף שם רב בלבד, בלי ערוץ. יוצגו רק שיעורים ששם הרב מופיע בכותרת או בערוץ שלהם.") }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = Gold) }
            Text("ניהול רבנים", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Text("הוספה לפי שם: רושמים שם רב, למשל דלויה או הרב דלויה, ורק שיעורים שמתאימים לשם יופיעו. אפשר גם לאשר ערוץ שלם בנפרד.", color = Muted, fontSize = 13.sp)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("שם רב, לדוגמה: דלויה או הרב יגאל כהן") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true, shape = RoundedCornerShape(16.dp)
        )
        Button(
            onClick = {
                val rabbi = nameOnlyRabbi(query)
                if (approved.any { it.channelId == rabbi.channelId }) {
                    message = "${rabbi.name} כבר ברשימה לפי שם."
                } else {
                    onApprove(rabbi)
                    message = "${rabbi.name} נוסף לפי שם. במסך הראשי יופיעו רק שיעורים שמתאימים לשם שלו."
                    query = ""
                }
            },
            enabled = query.trim().length >= 2 && !searching,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
        ) {
            Icon(Icons.Default.PersonAdd, null)
            Spacer(Modifier.width(8.dp))
            Text("הוספת שם רב")
        }
        OutlinedButton(
            onClick = {
                searching = true
                results = emptyList()
                message = "מחפש ערוצים שעומדים בכללי הסינון..."
                scope.launch {
                    val found = withContext(Dispatchers.IO) {
                        runCatching {
                            searchIsraeliRabbisAutomatically(query)
                        }.getOrElse { error ->
                            emptyList<Rabbi>() to "החיפוש נכשל: ${error.message ?: "שגיאת חיבור"}. אפשר לנסות שוב."
                        }
                    }
                    results = found.first
                    message = found.second
                    searching = false
                }
            },
            enabled = query.trim().length >= 2 && !searching,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
        ) {
            if (searching) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text("או חיפוש ערוץ שלם לאישור")
        }
        Surface(color = Panel, shape = RoundedCornerShape(16.dp)) {
            Text("הכול חינמי ובלי מפתח. בהוספה לפי שם לא מאשרים ערוץ: האפליקציה מחפשת שיעורים ומסננת רק את אלה שכל שם הרב מופיע בכותרת או בערוץ שלהם. אישור ערוץ שלם דורש שם עברי שמתחיל ב״הרב״, בלי קשר למדינת הערוץ.", color = Muted, modifier = Modifier.padding(14.dp), fontSize = 12.sp)
        }
        Text(message, color = Muted, fontSize = 12.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(results, key = { it.channelId }) { rabbi ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(rabbi.name, color = Cream, fontWeight = FontWeight.SemiBold)
                        Text("ערוץ בעברית · עומד בתנאי הסף", color = Muted, fontSize = 11.sp)
                    }
                    Button(
                        onClick = { onApprove(rabbi); results = results.filterNot { it.channelId == rabbi.channelId } },
                        enabled = approved.none { it.channelId == rabbi.channelId },
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                    ) { Text(if (approved.any { it.channelId == rabbi.channelId }) "אושר" else "אישור") }
                }
            }
        }
    }
}


/**
 * Free, no-key YouTube access through YouTube's public web pages.
 * No API key, account, server or paid service is required.
 * A channel is accepted when its official Hebrew title starts with "הרב",
 * wherever the channel is based. Lesson titles must be Hebrew.
 */
private fun searchIsraeliRabbisAutomatically(query: String): Pair<List<Rabbi>, String> {
    val typedQuery = query.trim()
    if (typedQuery.length < 2) return emptyList<Rabbi>() to "יש להקליד שם או חלק משם הרב."
    val cleanQuery = if (typedQuery.startsWith("הרב")) typedQuery else "הרב $typedQuery"

    val candidates = try {
        val searchUrl = URL(
            "https://www.youtube.com/results?search_query=" +
                java.net.URLEncoder.encode(cleanQuery, "UTF-8") + "&hl=he&gl=IL"
        )
        val html = readYouTubePage(searchUrl)
        val initialData = extractYtInitialData(html)
            ?: throw IllegalStateException("לא התקבלו נתוני ערוצים קריאים")
        collectYouTubeChannelCandidates(initialData)
            .filter { (name, id) -> name.startsWith("הרב") && id.startsWith("UC") && id.length > 10 }
            .distinctBy { it.second }
            .take(12)
    } catch (error: Exception) {
        return emptyList<Rabbi>() to friendlyConnectionError(error)
    }

    if (candidates.isEmpty()) {
        return emptyList<Rabbi>() to "לא נמצאו ערוצים ששמם מתחיל ב״הרב״. נסה שם מדויק יותר."
    }

    val verified = candidates.mapNotNull { (_, channelId) -> verifyIsraeliRabbiChannel(channelId) }
        .distinctBy { it.channelId }
    return verified to if (verified.isEmpty()) {
        "נמצאו ${candidates.size} ערוצים, אבל שמם לא עמד בסינון העברית. לא אושרו תוצאות."
    } else {
        "נמצאו ${verified.size} ערוצים מאומתים מתוך ${candidates.size} שנבדקו. אפשר לאשר את הרבנים מהרשימה."
    }
}

private fun verifyIsraeliRabbiChannel(channelId: String): Rabbi? = runCatching {
    val page = readYouTubePage(URL("https://www.youtube.com/channel/$channelId/about?hl=en"))
    val officialTitle = extractYouTubeMetaContent(page, "og:title")
        ?.replace(" - YouTube", "")?.trim() ?: return@runCatching null
    if (!officialTitle.startsWith("הרב") || !hasHebrewTitle(officialTitle)) return@runCatching null
    val initialData = extractYtInitialData(page)
    val country = initialData?.let { collectYouTubeCountryValues(it).firstOrNull() }.orEmpty()
    Rabbi(officialTitle, channelId, "https://www.youtube.com/channel/$channelId", country)
}.getOrNull()

private fun collectYouTubeChannelCandidates(root: JSONObject): List<Pair<String, String>> {
    val found = linkedMapOf<String, String>()
    fun textOf(value: JSONObject?): String {
        if (value == null) return ""
        value.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
        value.optString("content").takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = value.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).mapNotNull { runs.optJSONObject(it)?.optString("text") }
            .joinToString("").trim()
    }
    fun add(name: String, id: String) {
        if (name.isNotBlank() && id.startsWith("UC") && id.length > 10) found.putIfAbsent(id, name.trim())
    }
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("channelRenderer")?.let { channel ->
                    add(textOf(channel.optJSONObject("title")), channel.optString("channelId"))
                }
                value.optJSONObject("videoRenderer")?.let { video ->
                    listOf("ownerText", "longBylineText", "shortBylineText").forEach { key ->
                        val runs = video.optJSONObject(key)?.optJSONArray("runs") ?: return@forEach
                        for (i in 0 until runs.length()) {
                            val run = runs.optJSONObject(i) ?: continue
                            val browseId = run.optJSONObject("navigationEndpoint")
                                ?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                            add(run.optString("text"), browseId)
                        }
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) walk(value.opt(keys.next()))
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return found.map { (id, name) -> name to id }
}

/** Plain-Hebrew reason, so weak reception is not confused with a YouTube block. */
private fun friendlyConnectionError(error: Throwable): String = when (error) {
    is java.net.UnknownHostException ->
        "לא הצלחנו להגיע ליוטיוב: אין קליטה או שהרשת חוסמת את הכתובת. נסה שוב כשיש קליטה."
    is java.net.SocketTimeoutException ->
        "החיבור ליוטיוב איטי מדי ולא הסתיים בזמן, כנראה בגלל קליטה חלשה. נסה שוב."
    is java.net.ConnectException ->
        "לא הצלחנו להתחבר ליוטיוב. בדוק קליטה או Wi-Fi ונסה שוב."
    is javax.net.ssl.SSLException ->
        "החיבור המאובטח ליוטיוב נכשל, כנראה בגלל רשת או סינון. נסה רשת אחרת."
    else -> {
        val message = error.message.orEmpty()
        when {
            message.contains("429") -> "יוטיוב הגביל זמנית את הבקשות מהמכשיר. זו לא בעיית קליטה, נסה שוב בעוד כמה דקות."
            message.contains("403") -> "יוטיוב חסם זמנית את הבקשה מהמכשיר. זו לא בעיית קליטה, נסה שוב בעוד כמה דקות."
            message.contains("אין נתוני הפעלה") -> "יוטיוב לא החזיר נתוני הפעלה לשיעור הזה. נסה שוב, ואם זה חוזר נסה שיעור אחר."
            message.isNotBlank() -> "טעינת השיעורים נכשלה: $message"
            else -> "טעינת השיעורים נכשלה. נסה שוב."
        }
    }
}

private fun readYouTubePage(url: URL): String {
    var lastError: Exception? = null
    // Weak reception gets real retries instead of one short attempt.
    for (attempt in 1..4) {
        try {
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 25000
            connection.requestMethod = "GET"
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"
            )
            connection.setRequestProperty("Accept-Language", "he-IL,he;q=0.9,en;q=0.8")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            connection.setRequestProperty("Cookie", "CONSENT=YES+cb.20240101-00-p0.he+FX+1; SOCS=CAI")
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("השרת החזיר שגיאה $code")
                return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val output = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        output.append(buffer, 0, count)
                        if (output.length > 8 * 1024 * 1024) {
                            throw IllegalStateException("הדף גדול מדי לבדיקה בטוחה")
                        }
                    }
                    val html = output.toString()
                    if (!html.contains("ytInitialData")) {
                        throw java.io.IOException("התקבל דף בלי נתוני שיעורים")
                    }
                    html
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            lastError = error
            val message = error.message.orEmpty()
            val retryable = error is java.io.IOException ||
                message.contains("429") || Regex("שגיאה 5\\d\\d").containsMatchIn(message)
            if (!retryable || attempt == 4) throw error
            Thread.sleep(when (attempt) { 1 -> 2000L; 2 -> 4000L; else -> 7000L })
        }
    }
    throw lastError ?: IllegalStateException("טעינת השיעורים נכשלה")
}

private fun extractYouTubeMetaContent(html: String, property: String): String? {
    val escaped = Regex.escape(property)
    val patterns = listOf(
        Regex("""<meta[^>]*property=["']$escaped["'][^>]*content=["']([^"']*)["'][^>]*>""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]*content=["']([^"']*)["'][^>]*property=["']$escaped["'][^>]*>""", RegexOption.IGNORE_CASE)
    )
    val raw = patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.getOrNull(1) } ?: return null
    return raw.replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
}

private fun extractYtInitialData(html: String): JSONObject? =
    extractJsonAfterMarker(html, "ytInitialData")

private fun extractJsonAfterMarker(html: String, markerName: String): JSONObject? {
    val marker = html.indexOf(markerName)
    if (marker < 0) return null
    val start = html.indexOf('{', marker)
    if (start < 0) return null
    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until html.length) {
        val character = html[index]
        if (inString) {
            if (escaped) escaped = false
            else if (character == '\\') escaped = true
            else if (character == '"') inString = false
        } else {
            when (character) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return runCatching { JSONObject(html.substring(start, index + 1)) }.getOrNull()
                    }
                }
            }
        }
        if (index - start > 8 * 1024 * 1024) return null
    }
    return null
}

private fun collectYouTubeCountryValues(root: Any?): List<String> {
    val values = mutableListOf<String>()
    fun directCountryFields(obj: JSONObject) {
        listOf("country", "countryCode", "countryName").forEach { key ->
            when (val value = obj.opt(key)) {
                is String -> if (value.isNotBlank()) values.add(value.trim())
                is JSONObject -> value.optString("simpleText").takeIf { it.isNotBlank() }
                    ?.let { values.add(it.trim()) }
                else -> Unit
            }
        }
    }
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if ((key == "channelMetadataRenderer" || key == "aboutChannelViewModel") &&
                        child is JSONObject
                    ) directCountryFields(child)
                    walk(child)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return values.distinct()
}

/**
 * Loads recent public videos only from channels the user approved.
 * Duration comes from YouTube's public channel videos page, so the
 * short / medium / full categories work without an API key.
 */
private fun fetchApprovedRabbiVideos(rabbis: List<Rabbi>): List<RabbiVideo> {
    val approved = rabbis.filter { rabbi ->
        rabbi.isNameOnly ||
            (rabbi.name.startsWith("הרב") && hasHebrewTitle(rabbi.name) &&
                rabbi.channelId.startsWith("UC") && rabbi.channelId.length > 10)
    }.distinctBy { it.channelId }.take(20)
    require(approved.isNotEmpty()) { "אין רבנים ברשימה לטעינה." }

    val videos = mutableListOf<RabbiVideo>()
    var failures = 0
    var lastError: Throwable? = null
    approved.forEach { rabbi ->
        val result = runCatching {
            if (rabbi.isNameOnly) {
                // Name-only rabbi: search lessons and keep only exact name matches.
                val query = java.net.URLEncoder.encode("\"${rabbi.name}\" שיעור", "UTF-8")
                val page = readYouTubePage(
                    URL("https://www.youtube.com/results?search_query=$query&hl=he&gl=IL")
                )
                val initialData = extractYtInitialData(page)
                    ?: throw IllegalStateException("לא התקבלו נתוני סרטונים")
                collectSearchVideos(initialData, rabbi.name)
            } else {
                val page = readYouTubePage(
                    URL("https://www.youtube.com/channel/${rabbi.channelId}/videos?hl=he&gl=IL")
                )
                val initialData = extractYtInitialData(page)
                    ?: throw IllegalStateException("לא התקבלו נתוני סרטונים")
                collectChannelVideos(initialData, rabbi.name)
            }
        }
        result.onSuccess { videos += it }.onFailure { failures++; lastError = it }
    }
    if (videos.isEmpty() && failures == approved.size) {
        throw IllegalStateException(
            lastError?.let { friendlyConnectionError(it) }
                ?: "לא הצלחנו לטעון שיעורים כרגע. נסה שוב."
        )
    }
    return videos.distinctBy { it.id }.sortedNewestFirst()
}

private fun collectChannelVideos(root: JSONObject, channelName: String): List<RabbiVideo> {
    val found = linkedMapOf<String, RabbiVideo>()
    fun parseDuration(text: String): Int {
        val parts = text.trim().split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }
    fun findDuration(value: Any?): Int {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("thumbnailBadgeViewModel")?.optString("text")
                    ?.let { parseDuration(it) }?.takeIf { it > 0 }?.let { return it }
                value.optJSONObject("lengthText")?.optString("simpleText")
                    ?.let { parseDuration(it) }?.takeIf { it > 0 }?.let { return it }
                val keys = value.keys()
                while (keys.hasNext()) {
                    val duration = findDuration(value.opt(keys.next()))
                    if (duration > 0) return duration
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                val duration = findDuration(value.opt(i))
                if (duration > 0) return duration
            }
        }
        return 0
    }
    fun titleOf(value: JSONObject?): String {
        if (value == null) return ""
        value.optString("content").takeIf { it.isNotBlank() }?.let { return it.trim() }
        value.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = value.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).mapNotNull { runs.optJSONObject(it)?.optString("text") }
            .joinToString("").trim()
    }
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("lockupViewModel")?.let { lockup ->
                    val id = lockup.optString("contentId")
                    val type = lockup.optString("contentType")
                    val title = titleOf(
                        lockup.optJSONObject("metadata")
                            ?.optJSONObject("lockupMetadataViewModel")
                            ?.optJSONObject("title")
                    )
                    val duration = findDuration(lockup)
                    if (id.isNotBlank() && title.isNotBlank() && duration > 0 && hasHebrewTitle(title) &&
                        (type.isBlank() || type.contains("VIDEO"))
                    ) {
                        found.putIfAbsent(
                            id,
                            RabbiVideo(id, title, channelName, duration,
                                "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                                parsePublishedAtMs(findPublishedLabel(lockup)),
                                findPublishedLabel(lockup))
                        )
                    }
                }
                value.optJSONObject("videoRenderer")?.let { video ->
                    val id = video.optString("videoId")
                    val title = titleOf(video.optJSONObject("title"))
                    val duration = findDuration(video)
                    if (id.isNotBlank() && title.isNotBlank() && duration > 0 && hasHebrewTitle(title)) {
                        found.putIfAbsent(
                            id,
                            RabbiVideo(id, title, channelName, duration,
                                "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                                parsePublishedAtMs(findPublishedLabel(video)),
                                findPublishedLabel(video))
                        )
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) walk(value.opt(keys.next()))
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return found.values.toList().sortedNewestFirst()
}

/** Search results filtered strictly to lessons whose title/channel match the rabbi name. */
private fun collectSearchVideos(root: JSONObject, rabbiName: String): List<RabbiVideo> {
    val found = linkedMapOf<String, RabbiVideo>()
    fun parseDuration(text: String): Int {
        val parts = text.trim().split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }
    fun textOf(value: JSONObject?): String {
        if (value == null) return ""
        value.optString("content").takeIf { it.isNotBlank() }?.let { return it.trim() }
        value.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = value.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).mapNotNull { runs.optJSONObject(it)?.optString("text") }
            .joinToString("").trim()
    }
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("lockupViewModel")?.let { lockup ->
                    val id = lockup.optString("contentId")
                    val type = lockup.optString("contentType")
                    val metadata = lockup.optJSONObject("metadata")
                        ?.optJSONObject("lockupMetadataViewModel")
                    val title = textOf(metadata?.optJSONObject("title"))
                    val durationText = Regex("\\d+:\\d{2}(:\\d{2})?")
                        .find(lockup.toString())?.value.orEmpty()
                    val duration = parseDuration(durationText)
                    if (id.isNotBlank() && title.isNotBlank() && duration > 0 &&
                        hasHebrewTitle(title) && matchesRabbiName(title, "", rabbiName) &&
                        (type.isBlank() || type.contains("VIDEO"))
                    ) {
                        found.putIfAbsent(
                            id,
                            RabbiVideo(id, title, rabbiName, duration,
                                "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                                parsePublishedAtMs(findPublishedLabel(lockup)),
                                findPublishedLabel(lockup))
                        )
                    }
                }
                value.optJSONObject("videoRenderer")?.let { video ->
                    val id = video.optString("videoId")
                    val title = textOf(video.optJSONObject("title"))
                    val channel = listOf("ownerText", "longBylineText", "shortBylineText")
                        .firstNotNullOfOrNull { key ->
                            textOf(video.optJSONObject(key)).takeIf { it.isNotBlank() }
                        }.orEmpty()
                    val duration = parseDuration(textOf(video.optJSONObject("lengthText")))
                    if (id.isNotBlank() && title.isNotBlank() && duration > 0 && hasHebrewTitle(title) &&
                        matchesRabbiName(title, channel, rabbiName)
                    ) {
                        found.putIfAbsent(
                            id,
                            RabbiVideo(id, title, channel.ifBlank { rabbiName }, duration,
                                "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                                parsePublishedAtMs(findPublishedLabel(video)),
                                findPublishedLabel(video))
                        )
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) walk(value.opt(keys.next()))
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
        }
    }
    walk(root)
    return found.values.toList().sortedNewestFirst()
}

private fun readApi(url: URL): String {
    val connection = url.openConnection() as HttpURLConnection
    connection.connectTimeout = 15000
    connection.readTimeout = 15000
    connection.requestMethod = "GET"
    connection.setRequestProperty("User-Agent", "KolHaTorah-Android")
    return try {
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP ${connection.responseCode}")
        body
    } finally {
        connection.disconnect()
    }
}


@Composable
private fun FavoritesScreen(
    rabbis: List<Rabbi>,
    onOpenVideo: (List<RabbiVideo>, RabbiVideo) -> Unit,
    playback: LessonPlaybackController,
    onExpandPlayer: () -> Unit
) {
    val cacheKey = "fav:" + rabbis.joinToString(",") { it.channelId }
    var videos by remember {
        mutableStateOf(if (LessonCache.key == cacheKey) LessonCache.videos else emptyList())
    }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(rabbis.map { it.channelId }) {
        if (LessonCache.key == cacheKey && LessonCache.videos.isNotEmpty()) {
            videos = LessonCache.videos
            status = "נמצאו ${videos.size} שיעורים מהרבנים המועדפים."
            return@LaunchedEffect
        }
        if (rabbis.isEmpty()) {
            videos = emptyList()
            status = ""
            return@LaunchedEffect
        }
        loading = true
        status = "טוען שיעורים מהרבנים המועדפים..."
        val result = withContext(Dispatchers.IO) {
            runCatching { fetchApprovedRabbiVideos(rabbis) }
        }
        result.fold(
            onSuccess = {
                videos = it
                LessonCache.key = cacheKey
                LessonCache.videos = it
                status = if (it.isEmpty()) "לא נמצאו כרגע שיעורים מהרבנים המועדפים."
                    else "נמצאו ${it.size} שיעורים מהרבנים המועדפים."
            },
            onFailure = { status = "טעינת השיעורים נכשלה: ${it.message ?: "שגיאת חיבור"}" }
        )
        loading = false
    }

    val sortedVideos = videos.sortedNewestFirst()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("מועדפים", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("רק שיעורים מהרבנים שסימנת כמועדפים.", color = Muted, fontSize = 13.sp)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
            if (status.isNotBlank()) Text(status, color = Muted, fontSize = 12.sp)
        }
        if (rabbis.isEmpty()) {
            item {
                EmptyState(Icons.Default.BookmarkBorder, "אין עדיין מועדפים", "אפשר לסמן רבנים כמועדפים במסך הראשי.", null, {})
            }
        }
        items(sortedVideos, key = { it.id }) { video ->
            VideoCard(video, playback, onExpandPlayer) { onOpenVideo(sortedVideos, video) }
        }
    }
}

@Composable
private fun SettingsScreen(
    videoQuality: String, onVideoQuality: (String) -> Unit,
    audioQuality: String, onAudioQuality: (String) -> Unit,
    playbackMode: String, onPlaybackMode: (String) -> Unit,
    rabbis: List<Rabbi>, onAddRabbi: () -> Unit, volumePercent: Int, onVolumeChange: (Int) -> Unit, onRemove: (Rabbi) -> Unit
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("הגדרות", color = Cream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("התאמה אישית של קול הרב", color = Muted, fontSize = 13.sp)
        }
        item {
            SettingsSection("חיפוש ושיעורים", "חינמי, בלי מפתח ובלי חשבון") {
                Text("הכול בתוך האפליקציה: רק שיעורים שמתאימים לשמות הרבנים שהוספת או מערוצים שאישרת, עם תמונות, לפי הסינונים. אין חיפוש פתוח ואין המלצות.", color = Muted, fontSize = 12.sp)
                Text("אפשר להוסיף שם רב בלי ערוץ, למשל הרב דלויה, ויוצגו רק שיעורים שכל שם הרב מופיע בכותרת או בערוץ שלהם. אישור ערוץ שלם דורש שם עברי שמתחיל ב״הרב״, בלי קשר למדינת הערוץ.", color = Gold, fontSize = 12.sp)
                Text("השיעורים מחולקים לפי אורך: קצרים עד 3 דקות, בינוניים 3–20 דקות, ומלאים מעל 20 דקות.", color = Muted, fontSize = 12.sp)
            }
        }
        item {
            SettingsSection("איכות הפעלה", "ברירת מחדל: אוטומטית · ניתן לשנות בכל עת") {
                ChoiceRow(listOf("נמוכה", "אוטומטית", "רגילה", "גבוהה"), videoQuality, onVideoQuality)
                Divider(color = Panel2)
                Text("איכות שמע", color = Cream, fontWeight = FontWeight.Medium)
                ChoiceRow(listOf("נמוכה", "אוטומטית", "רגילה", "גבוהה"), audioQuality, onAudioQuality)
                Divider(color = Panel2)
                Text("הפעלת הרצאות", color = Cream, fontWeight = FontWeight.Medium)
                ChoiceRow(listOf("וידאו", "אודיו", "בחירה בכל סרטון"), playbackMode, onPlaybackMode)
                Text("הבחירות באמת משנות את הניגון: נמוכה עד 240p, אוטומטית מתחילה תוך שניות באיכות נמוכה ועולה לפי הקליטה כמו יוטיוב, רגילה מתחילה ב־360p, גבוהה האיכות הגבוהה הזמינה. אפשר גם להחליף וידאו/אודיו ואיכות בתוך הנגן עצמו.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            SettingsSection("עוצמת שמע", "בחירה בין 0% ל־200% בקפיצות של 25%") {
                Text("$volumePercent%", color = Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Slider(value = volumePercent.toFloat(), onValueChange = { onVolumeChange((it / 25f).toInt() * 25) }, valueRange = 0f..200f, steps = 7)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0%", color = Muted, fontSize = 10.sp)
                    Text("100% רגיל", color = Muted, fontSize = 10.sp)
                    Text("200%", color = Muted, fontSize = 10.sp)
                }
                Text("השיעורים מתנגנים בנגן של קול הרב בלבד, בלי ממשק חיצוני.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            SettingsSection("ניהול רבנים", "${rabbis.size} רבנים ברשימה") {
                Button(onClick = onAddRabbi, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink), modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.PersonAdd, null)
                    Spacer(Modifier.width(8.dp))
                    Text("חיפוש והוספת רב")
                }
                if (rabbis.isEmpty()) Text("עדיין אין רבנים ברשימה.", color = Muted)
                rabbis.forEach { rabbi ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rabbi.name, color = Cream)
                            Text(if (rabbi.isNameOnly) "לפי שם בלבד" else "ערוץ מאושר", color = Muted, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onRemove(rabbi) }) { Text("הסר", color = Color(0xFFE58D83)) }
                    }
                }
            }
        }
        item {
            SettingsSection("עדכוני אפליקציה", "בדיקה אוטומטית מול מאגר GitHub הרשמי") {
                var updateStatus by remember { mutableStateOf("בודק את הגרסה האחרונה במאגר...") }
                var releaseUrl by remember { mutableStateOf("https://github.com/a0556750456-eng/kol-hatorah-android/releases") }
                var checking by remember { mutableStateOf(false) }
                val updateContext = LocalContext.current
                val scope = rememberCoroutineScope()
                fun checkForUpdates() {
                    checking = true
                    updateStatus = "בודק עדכונים..."
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val json = JSONArray(readApi(URL("https://api.github.com/repos/a0556750456-eng/kol-hatorah-android/releases")))
                                val release = (0 until json.length())
                                    .mapNotNull { json.optJSONObject(it) }
                                    .firstOrNull { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
                                if (release == null) null
                                else {
                                    val assets = release.optJSONArray("assets") ?: JSONArray()
                                    val apkUrl = (0 until assets.length())
                                        .mapNotNull { assets.optJSONObject(it) }
                                        .firstOrNull { it.optString("name").endsWith(".apk", true) }
                                        ?.optString("browser_download_url").orEmpty()
                                    Pair(release.optString("tag_name"), apkUrl.ifBlank { release.optString("html_url") })
                                }
                            }
                        }
                        result.onSuccess { release ->
                            if (release == null) {
                                updateStatus = "אין עדיין גרסה שפורסמה ב-GitHub. החיבור למאגר תקין."
                            } else {
                                if (release.second.isNotBlank()) releaseUrl = release.second
                                updateStatus = "הגרסה האחרונה במאגר: ${release.first} · הגרסה המותקנת: ${BuildConfig.VERSION_NAME}"
                            }
                        }.onFailure { error ->
                            updateStatus = when (error) {
                                is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                                    "אין חיבור לרשת כרגע. בדוק Wi‑Fi או נתונים סלולריים ונסה שוב."
                                else -> "בדיקת העדכונים נכשלה מול GitHub. נסה שוב מאוחר יותר."
                            }
                        }
                        checking = false
                    }
                }
                LaunchedEffect(Unit) { checkForUpdates() }
                Text(updateStatus, color = Muted, fontSize = 12.sp)
                Button(onClick = { checkForUpdates() }, enabled = !checking, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                    Text(if (checking) "בודק..." else "בדוק עדכון עכשיו")
                }
                OutlinedButton(onClick = { openExternal(updateContext, releaseUrl) }, modifier = Modifier.fillMaxWidth()) {
                    Text("הורדת העדכון")
                }
                Text("הבדיקה מתבצעת אוטומטית בכניסה להגדרות. התקנת APK מחייבת אישור משתמש, והעדכון יפעל רק אם קובץ ההתקנה פורסם וחתום באותו מפתח של האפליקציה המותקנת.", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            Text("קול הרב · גרסה ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SettingsSection(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Cream, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, color = Gold, fontSize = 12.sp)
        }
        content()
    }
}

@Composable
private fun ChoiceRow(options: List<String>, selected: String, onSelected: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelected(option) },
                label = { Text(option, fontSize = 11.sp) },
                modifier = Modifier.weight(1f),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Gold, selectedLabelColor = Ink,
                    labelColor = Muted
                )
            )
        }
    }
}

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String, body: String, button: String?, onClick: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(34.dp))
        Text(title, color = Cream, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center)
        Text(body, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
        if (button != null) {
            Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                Text(button)
            }
        }
    }
}

private fun openExternal(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}


private fun parseRabbisJson(json: String): List<Rabbi> = runCatching {
    val array = JSONArray(json)
    (0 until array.length()).mapNotNull { i ->
        runCatching {
            val item = array.getJSONObject(i)
            val name = item.optString("name").trim()
            if (name.isBlank()) null
            else Rabbi(
                name,
                item.optString("channelId").ifBlank { "NAME:" + normalizeHebrew(name) },
                item.optString("channelUrl"),
                item.optString("countryCode")
            )
        }.getOrNull()
    }
}.getOrDefault(emptyList())

private fun loadRabbis(prefs: android.content.SharedPreferences): List<Rabbi> {
    // Main copy, then backup copy, then the plain-names list. A name the
    // user added must survive close/reopen even if one copy is damaged.
    val main = parseRabbisJson(prefs.getString("approved_rabbis", "[]") ?: "[]")
    val backup = parseRabbisJson(prefs.getString("approved_rabbis_backup", "[]") ?: "[]")
    val plainNames = (prefs.getString("rabbi_names", "") ?: "")
        .split("\n").map { it.trim() }.filter { it.isNotBlank() }
        .map { nameOnlyRabbi(it) }
    return (main + backup + plainNames).distinctBy { it.channelId }
}

private fun saveRabbis(prefs: android.content.SharedPreferences, rabbis: List<Rabbi>) {
    val array = JSONArray()
    rabbis.forEach { rabbi ->
        array.put(JSONObject().put("name", rabbi.name).put("channelId", rabbi.channelId).put("channelUrl", rabbi.channelUrl).put("countryCode", rabbi.countryCode))
    }
    val json = array.toString()
    val names = rabbis.joinToString("\n") { it.name }
    // commit() writes to disk immediately, so closing the app right after
    // adding a rabbi cannot lose the name the way async apply() could.
    prefs.edit()
        .putString("approved_rabbis", json)
        .putString("approved_rabbis_backup", json)
        .putString("rabbi_names", names)
        .commit()
}
