package com.iptv.live.player.mp2

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoConfig
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer

/**
 * 处理 `audio/mpeg-L1 / L2` 的音频渲染器。
 *
 * 系统解码器里没有 MP2，默认的 [androidx.media3.exoplayer.audio.MediaCodecAudioRenderer]
 * 会判定该音轨不支持 → 整条音轨不选中 → 有画面没声音。
 * 这里补一个纯软件实现，AudioSink、音量、A/V 同步全部复用 media3 现成逻辑。
 */
@OptIn(UnstableApi::class)
class Mp2AudioRenderer(
    eventHandler: Handler? = null,
    eventListener: AudioRendererEventListener? = null,
    audioSink: AudioSink,
) : DecoderAudioRenderer<Mp2AudioDecoder>(eventHandler, eventListener, audioSink) {

    override fun getName(): String = "Mp2AudioRenderer"

    override fun supportsFormatInternal(format: Format): Int {
        val mime = format.sampleMimeType
        if (mime != MimeTypes.AUDIO_MPEG_L2 && mime != MimeTypes.AUDIO_MPEG_L1) {
            return C.FORMAT_UNSUPPORTED_TYPE
        }
        // 软解不做 DRM
        if (format.drmInitData != null) return C.FORMAT_UNSUPPORTED_TYPE
        // 软解输出固定 16bit PCM，只要 AudioSink 认这个格式就能播
        val out = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(if (format.sampleRate > 0) format.sampleRate else 48_000)
            .setChannelCount(if (format.channelCount > 0) format.channelCount else 2)
            .build()
        return if (sinkSupportsFormat(out)) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): Mp2AudioDecoder =
        Mp2AudioDecoder()

    override fun getOutputFormat(decoder: Mp2AudioDecoder): Format = decoder.outputFormat
}
