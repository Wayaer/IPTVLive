package com.iptv.live.player.mp2

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import java.io.InputStream

/**
 * MPEG-1/2 Layer I & II 软件解码器（复用 jlayer 的纯 Java 解码层）。
 *
 * 存在的唯一原因：Android 系统只带 `audio/mpeg`（Layer III）解码器，没有
 * `audio/mpeg-L2`，所以国内 IPTV 里那些 MP2 音轨会被 ExoPlayer 判定为不支持、
 * 整条音轨被跳过 —— 表现就是「有画面没声音」。
 *
 * 输入是 [SimpleDecoder] 推过来的 `DecoderInputBuffer`（TS 抽取器给出的已经是
 * 帧对齐的整帧），输出 16bit PCM，交给 media3 的 AudioSink 播放（音量、A/V 同步
 * 全部沿用 media3，不自己算时钟）。
 */
@OptIn(UnstableApi::class)
class Mp2AudioDecoder : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, Mp2DecoderException>(
    newInputBuffers(),
    newOutputBuffers(),
) {

    /**
     * 可换数据的输入流。
     *
     * 关键点：jlayer 的 [Decoder] 会记住第一次构造时拿到的 [Bitstream]（内部再持有
     * Source），所以要跨帧保留解码器状态（合成滤波器），就必须让 Bitstream / 流
     * 对象本身保持不变、只替换里面的数据。
     */
    private class RefillStream : InputStream() {
        private var buf: ByteArray = EMPTY
        private var pos = 0
        private var end = 0

        fun setData(bytes: ByteArray) {
            buf = bytes
            pos = 0
            end = bytes.size
        }

        override fun read(): Int = if (pos < end) buf[pos++].toInt() and 0xFF else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val n = minOf(len, end - pos)
            if (n <= 0) return -1
            System.arraycopy(buf, pos, b, off, n)
            pos += n
            return n
        }

        override fun available(): Int = end - pos

        override fun skip(n: Long): Long {
            val delta = minOf(n, (end - pos).toLong()).toInt()
            pos += delta
            return delta.toLong()
        }

        private companion object {
            val EMPTY = ByteArray(0)
        }
    }

    private var refill = RefillStream()
    private var bitstream = Bitstream(refill)
    private var decoder = Decoder()

    /** 解码出来的 PCM 暂存 */
    private var pcm = ShortArray(0)

    private var sampleRate = DEFAULT_SAMPLE_RATE
    private var channelCount = DEFAULT_CHANNEL_COUNT

    /** 只用于日志：确认解出来的是有效波形而不是静音 */
    private var frameCounter = 0

    init {
        // 单帧几十~几百字节，给个够用的初始容量，避免首帧就扩容
        setInitialInputBufferSize(8 * 1024)
    }

    /** 给 media3 的 AudioSink 用：PCM 16bit */
    val outputFormat: Format
        get() = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelCount(channelCount)
            .build()

    override fun getName(): String = "Mp2AudioDecoder"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): SimpleDecoderOutputBuffer =
        SimpleDecoderOutputBuffer { buffer -> releaseOutputBuffer(buffer) }

    override fun createUnexpectedDecodeException(error: Throwable): Mp2DecoderException =
        Mp2DecoderException("MP2 解码失败", error)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: SimpleDecoderOutputBuffer,
        reset: Boolean,
    ): Mp2DecoderException? {
        if (reset) {
            // flush：换台/seek 后重新开始，丢干净的解码器状态
            refill = RefillStream()
            bitstream = Bitstream(refill)
            decoder = Decoder()
        }

        var samples = 0
        val data = inputBuffer.data
        if (data != null && data.remaining() > 0) {
            val bytes = ByteArray(data.remaining())
            data.get(bytes)
            refill.setData(bytes)
            samples = drainFrames()
        }

        // 这一段没凑出整帧：SimpleDecoder 没有「本帧无输出」的返回方式，只能交空缓冲
        if (samples == 0) {
            outputBuffer.init(inputBuffer.timeUs, 0)
            return null
        }

        val buffer = outputBuffer.init(inputBuffer.timeUs, samples * 2)
        buffer.asShortBuffer().put(pcm, 0, samples)
        return null
    }

    // ---------------------------------------------------------------- 内部

    /** 把 RefillStream 里当前这批数据中能解的整帧全部解掉，返回 PCM 采样数 */
    private fun drainFrames(): Int {
        var samples = 0
        var guard = 0
        while (guard++ < MAX_FRAMES_PER_INPUT) {
            val header = try {
                bitstream.readFrame()
            } catch (e: Exception) {
                // 伪同步 / 数据损坏：jlayer 自己会尝试跳帧，这里兜住继续
                Log.w(TAG, "readFrame failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            } ?: break // 本批数据读完

            try {
                val sample = decoder.decodeFrame(header, bitstream) as? SampleBuffer
                if (sample != null && sample.bufferLength > 0) {
                    samples = appendPcm(sample.buffer, sample.bufferLength, samples)
                    if (sample.sampleFrequency > 0) sampleRate = sample.sampleFrequency
                    if (sample.channelCount > 0) channelCount = sample.channelCount
                    if (++frameCounter % 500 == 0) {
                        Log.d(
                            TAG,
                            "frames=$frameCounter ${sampleRate}Hz/${channelCount}ch " +
                                "rms=${rmsOf(sample.buffer, sample.bufferLength)}"
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "decodeFrame failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                runCatching { bitstream.closeFrame() }
            }
        }
        return samples
    }

    private fun appendPcm(src: ShortArray, count: Int, used: Int): Int {
        val need = used + count
        if (pcm.size < need) {
            val bigger = ShortArray(maxOf(need, pcm.size * 2))
            System.arraycopy(pcm, 0, bigger, 0, used)
            pcm = bigger
        }
        System.arraycopy(src, 0, pcm, used, count)
        return need
    }

    private fun rmsOf(src: ShortArray, count: Int): Int {
        if (count <= 0) return 0
        var sum = 0.0
        for (i in 0 until count) {
            val v = src[i].toDouble()
            sum += v * v
        }
        return Math.sqrt(sum / count).toInt()
    }

    private companion object {
        const val TAG = "Mp2Decoder"
        const val DEFAULT_SAMPLE_RATE = 48_000
        const val DEFAULT_CHANNEL_COUNT = 2
        /** 单个输入 sample 里最多解这么多帧，防止畸形数据把解码线程卡死 */
        const val MAX_FRAMES_PER_INPUT = 64
    }
}

@Suppress("UNCHECKED_CAST")
private fun newInputBuffers(): Array<DecoderInputBuffer> =
    arrayOfNulls<DecoderInputBuffer>(4) as Array<DecoderInputBuffer>

@Suppress("UNCHECKED_CAST")
private fun newOutputBuffers(): Array<SimpleDecoderOutputBuffer> =
    arrayOfNulls<SimpleDecoderOutputBuffer>(4) as Array<SimpleDecoderOutputBuffer>
