package com.iptv.live.player

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.rtmp.RtmpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.iptv.live.player.mp2.Mp2RenderersFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 播放器对外暴露的状态。界面只依赖这个，不直接碰 ExoPlayer。
 */
data class PlayerUiState(
    val isBuffering: Boolean = true,
    val isPlaying: Boolean = false,
    val error: String? = null,
    val retryAttempt: Int = 0,
    val currentUrl: String = "",
)

/**
 * 直播播放控制器。
 *
 * 负责三件事：
 * 1. 按地址特征选对的 MediaSource（HLS / RTMP / 渐进式嗅探）
 * 2. 把 ExoPlayer 的回调收敛成 [PlayerUiState]
 * 3. 断流后自动重连，直播场景下这条最影响体验
 */
class LivePlayerController(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    // 自定义渲染器工厂：额外挂一个 MP2 软解渲染器
    // （系统没有 audio/mpeg-L2 解码器，会让 MP2 音轨的频道变成「有画无声」）
    val player: ExoPlayer = ExoPlayer.Builder(appContext, Mp2RenderersFactory(appContext)).build().apply {
        playWhenReady = true
        repeatMode = Player.REPEAT_MODE_OFF
    }

    private var currentHeaders: Map<String, String> = emptyMap()
    private var retryJob: Job? = null
    private var retryCount = 0
    /** 是否已经尝试过「强制按 MPEG-TS 解析」兜底 */
    private var tsFallbackUsed = false

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> _state.update {
                        it.copy(isBuffering = true, error = null)
                    }

                    Player.STATE_READY -> {
                        retryCount = 0
                        _state.update {
                            it.copy(isBuffering = false, error = null, retryAttempt = 0)
                        }
                    }

                    Player.STATE_ENDED -> {
                        // 直播流正常不会 ENDED，出现了就按断流处理
                        _state.update { it.copy(isBuffering = false, isPlaying = false) }
                        scheduleRetry("播放结束")
                    }

                    else -> Unit
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlayerError(error: PlaybackException) {
                val url = _state.value.currentUrl
                Log.w(TAG, "player error: code=${error.errorCodeName} url=$url", error)

                // 容器识别失败（IPTV 常见的裸 TS / udpxy 组播转 HTTP）：
                // 嗅探有时会失败，这里显式指定 MPEG-TS 再试一次，绕开嗅探。
                if (!tsFallbackUsed &&
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                    url.startsWith("http", true)
                ) {
                    tsFallbackUsed = true
                    Log.i(TAG, "retry as MPEG-TS: $url")
                    runCatching {
                        player.setMediaSource(buildMediaSource(url, currentHeaders, forceTs = true))
                        player.prepare()
                        player.playWhenReady = true
                    }
                    return
                }

                _state.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        error = friendlyMessage(error),
                    )
                }
                scheduleRetry(error.message ?: "播放错误")
            }
        })
    }

    /** 播放一个频道 */
    fun play(url: String, headers: Map<String, String> = emptyMap()) {
        if (url.isBlank()) return
        retryJob?.cancel()
        retryCount = 0
        tsFallbackUsed = false
        currentHeaders = headers
        _state.update {
            PlayerUiState(isBuffering = true, currentUrl = url)
        }
        Log.d(TAG, "play: $url")

        runCatching {
            // 先停掉上一个流，让它尽快释放连接：udpxy 这类组播转 HTTP 网关对
            // 同一客户端的并发会话有限制，旧 socket 不关会导致新频道拉不到数据
            player.stop()
            player.setMediaSource(buildMediaSource(url, headers))
            player.prepare()
            player.playWhenReady = true
        }.onFailure { e ->
            _state.update {
                it.copy(isBuffering = false, error = e.message ?: "无法开始播放")
            }
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun setVolume(volume: Float) {
        player.volume = volume.coerceIn(0f, 1f)
    }

    /** 用户手动重试：清零计数后重放当前地址 */
    fun retry() {
        retryJob?.cancel()
        retryCount = 0
        val url = _state.value.currentUrl
        if (url.isNotBlank()) play(url, currentHeaders)
    }

    fun release() {
        retryJob?.cancel()
        scope.cancel()
        player.release()
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 按地址特征挑选 MediaSource。
     *
     * - `.m3u8` → HLS（显式指定，因为很多直播地址没有后缀）
     * - `rtmp://` → RTMP（DefaultDataSource 不含 RTMP 协议）
     * - 其余 → Progressive，由 ExoPlayer 嗅探 TS / FLV / MP4 等
     */
    private fun buildMediaSource(
        url: String,
        headers: Map<String, String>,
        forceTs: Boolean = false,
    ): MediaSource {
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (forceTs) setMimeType(MimeTypes.VIDEO_MP2T) }
            .build()

        return when {
            url.startsWith("rtmp://", true) || url.startsWith("rtmps://", true) -> {
                ProgressiveMediaSource.Factory(RtmpDataSource.Factory())
                    .createMediaSource(item)
            }

            isHls(url) -> {
                HlsMediaSource.Factory(dataSourceFactory(headers))
                    .createMediaSource(item)
            }

            else -> DefaultMediaSourceFactory(dataSourceFactory(headers))
                .createMediaSource(item)
        }
    }

    private fun isHls(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http")) return false
        return lower.contains(".m3u8") || lower.contains("m3u8?") || lower.contains("type=m3u8")
    }

    private fun dataSourceFactory(headers: Map<String, String>): DefaultDataSource.Factory {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        if (headers.isNotEmpty()) {
            http.setDefaultRequestProperties(headers)
        }
        return DefaultDataSource.Factory(appContext, http)
    }

    /** 断流自动重连，最多 [MAX_RETRY] 次，间隔递增 */
    private fun scheduleRetry(reason: String) {
        if (retryCount >= MAX_RETRY) return
        val url = _state.value.currentUrl
        if (url.isBlank()) return

        retryJob?.cancel()
        retryJob = scope.launch {
            retryCount++
            _state.update {
                it.copy(retryAttempt = retryCount, isBuffering = true, error = null)
            }
            delay(1_500L * retryCount)
            // 重连期间用户可能已切台，重新取一次当前地址
            val latest = _state.value.currentUrl
            if (latest == url) {
                runCatching {
                    player.setMediaSource(buildMediaSource(url, currentHeaders))
                    player.prepare()
                    player.playWhenReady = true
                }
            }
        }
    }

    private fun friendlyMessage(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "网络连接失败，请检查网络或稍后重试"

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "源返回错误状态，地址可能已失效"

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "地址不存在（404）"

        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "视频格式不支持"

        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED ->
            "解码失败，该频道可能无法在此设备播放"

        else -> error.errorCodeName.ifBlank { "播放出错" }
    }

    private companion object {
        const val TAG = "IPTVPlayer"
        const val MAX_RETRY = 3
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) IPTVLive/1.0"
    }
}
