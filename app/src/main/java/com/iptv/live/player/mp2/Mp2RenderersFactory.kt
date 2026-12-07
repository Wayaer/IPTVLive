package com.iptv.live.player.mp2

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.util.ArrayList

/**
 * 在默认渲染器之外追加 [Mp2AudioRenderer]。
 *
 * 只影响 `audio/mpeg-L2 / L1`：AAC、AC3 等系统解码器支持的格式仍然走硬解，
 * 因为默认的 MediaCodecAudioRenderer 排在前面且会报「支持」。
 */
@OptIn(UnstableApi::class)
class Mp2RenderersFactory(context: Context) : DefaultRenderersFactory(context) {

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        super.buildAudioRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out,
        )
        out.add(Mp2AudioRenderer(eventHandler, eventListener, audioSink))
    }
}
