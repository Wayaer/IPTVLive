package com.iptv.live.data.repo

import android.content.Context
import android.net.Uri
import com.iptv.live.data.model.PlaylistSource
import com.iptv.live.data.model.SourceType
import com.iptv.live.data.parser.ParseResult
import com.iptv.live.data.parser.PlaylistParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * 按 [PlaylistSource] 读取内容并解析成频道列表。
 *
 * 远程走 OkHttp（带 UA / 超时 / 大小上限），本地支持 content:// 与文件路径。
 * 文本编码先按 UTF-8 试探，乱码比例高时回退 GBK —— 国内 IPTV 源不少是 GBK。
 */
class PlaylistFetcher(private val context: Context) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun fetch(source: PlaylistSource): Result<ParseResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = when (source.type) {
                SourceType.REMOTE -> download(source.location)
                SourceType.LOCAL -> readLocal(source.location)
            }
            if (bytes.isEmpty()) error("内容为空，地址可能已失效")

            val text = decodeText(bytes)
            val base = source.location.takeIf { source.type == SourceType.REMOTE }
            val result = PlaylistParser.parse(text, base)

            if (result.channels.isEmpty()) {
                error(result.warnings.firstOrNull() ?: "未解析到任何频道")
            }
            result
        }
    }

    // ---------------------------------------------------------------- 远程

    private fun download(rawUrl: String): ByteArray {
        val url = normalizeUrl(rawUrl)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("请求失败：HTTP ${response.code}")
            }
            val body = response.body ?: error("响应为空")
            val declared = body.contentLength()
            if (declared > MAX_BYTES) {
                error("文件过大（${declared / 1024 / 1024} MB），可能不是直播源列表")
            }
            body.byteStream().use { it.readAtMost(MAX_BYTES) }
        }
    }

    /** 用户可能只填了域名，补默认协议 */
    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    // ---------------------------------------------------------------- 本地

    private fun readLocal(location: String): ByteArray {
        return if (location.startsWith("content://")) {
            val uri = Uri.parse(location)
            context.contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_BYTES) }
                ?: error("无法打开所选文件，可能权限已失效")
        } else {
            val path = location.removePrefix("file://")
            val file = File(path)
            if (!file.exists()) error("文件不存在：$path")
            if (file.length() > MAX_BYTES) error("文件过大，可能不是直播源列表")
            file.inputStream().use { it.readAtMost(MAX_BYTES) }
        }
    }

    // ---------------------------------------------------------------- 编码

    private fun decodeText(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        val replacement = utf8.count { it == '\uFFFD' }
        // 乱码字符超过 2% 时按 GBK 重解
        if (replacement > 0 && replacement * 50 > utf8.length) {
            val gbk = runCatching { String(bytes, Charset.forName("GBK")) }.getOrNull()
            if (gbk != null && gbk.count { it == '\uFFFD' } < replacement) return gbk
        }
        return utf8
    }

    private fun InputStream.readAtMost(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read <= 0) break
            total += read
            if (total > limit) error("内容超过 ${limit / 1024 / 1024} MB 上限，已中止")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) IPTVLive/1.0"
    }
}
