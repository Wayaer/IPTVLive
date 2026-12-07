package com.iptv.live.data.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * 极简局域网服务：电视上开一个 HTTP 端口，手机扫码打开网页，把 M3U 地址发回来。
 *
 * 只做两件事：
 *  - GET  /        → 返回一个手机端可用的表单页
 *  - POST /submit  → 取出表单里的 url 参数，通过 [received] 交给界面
 *
 * 不需要 NodeJS：一个 ServerSocket + 手写几十行 HTTP 解析足够。
 */
class LanSourceServer {

    private var server: ServerSocket? = null
    private var job: Job? = null

    /** 手机提交上来的地址（主线程收集） */
    private val _received = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val received: SharedFlow<String> = _received

    var port: Int = 0
        private set

    var lanIp: String? = null
        private set

    /** 给二维码用的完整地址，服务器没起来时为 null */
    val address: String?
        get() = lanIp?.let { "http://$it:$port" }

    /**
     * 启动并返回可访问地址；拿不到局域网 IP 或端口占用且换端口也失败时返回 null。
     */
    fun start(scope: CoroutineScope): String? {
        stop()
        val ip = findLanIp() ?: return null
        val ss = bindSocket() ?: return null
        lanIp = ip
        server = ss
        port = ss.localPort
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                launch { runCatching { handle(client) } }
            }
        }
        return address
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { server?.close() }
        server = null
        port = 0
    }

    // ------------------------------------------------------------ 内部实现

    /** 先试固定端口（地址好记），被占用就让系统分配 */
    private fun bindSocket(): ServerSocket? {
        runCatching {
            return ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(DEFAULT_PORT), 8)
            }
        }
        return runCatching { ServerSocket(0) }.getOrNull()
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 8_000
            val input = socket.getInputStream()
            val head = readHead(input) ?: return
            val lines = head.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            val method = parts.getOrElse(0) { "GET" }.uppercase()
            val path = parts.getOrElse(1) { "/" }.substringBefore('?')

            val length = lines.asSequence()
                .drop(1)
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            val body = if (length > 0) String(readExactly(input, length), Charsets.UTF_8) else ""

            when {
                method == "POST" && path == "/submit" -> {
                    val url = extractUrl(body)
                    if (url.isNullOrBlank()) {
                        respond(socket, 400, page(title = "没收到地址", message = "请返回上一页重新粘贴直播源地址。", ok = false))
                    } else {
                        _received.tryEmit(url)
                        respond(socket, 200, page(title = "已发送到电视", message = "回到电视上点「添加」，就会开始校验这个地址。", ok = true))
                    }
                }
                else -> respond(socket, 200, FORM_PAGE)
            }
        }
    }

    /** 读到空行为止（HTTP 头），最多 8K，防止异常请求把内存吃掉 */
    private fun readHead(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        while (buffer.size() < 8 * 1024) {
            val b = input.read()
            if (b < 0) return null
            buffer.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> return String(buffer.toByteArray(), Charsets.UTF_8)
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(data, read, length - read)
            if (n < 0) break
            read += n
        }
        return if (read == length) data else data.copyOf(read)
    }

    /** 从 application/x-www-form-urlencoded 里取 url 参数 */
    private fun extractUrl(body: String): String? {
        val value = body.split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == "url" }
            ?.get(1)
            ?: return null
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value).trim()
    }

    private fun respond(socket: Socket, code: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val status = if (code == 200) "OK" else "Bad Request"
        val header = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(status).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.UTF_8))
            write(bytes)
            flush()
        }
    }

    companion object {
        private const val DEFAULT_PORT = 8899

        /** 找局域网 IPv4：优先 wlan / eth，排除热点与回环 */
        fun findLanIp(): String? {
            val candidates = runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && !it.isLoopback }
                    .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                    .flatMap { nic -> nic.inetAddresses.toList().filterIsInstance<Inet4Address>() }
                    .filter { it.isSiteLocalAddress && !it.isLoopbackAddress }
                    .mapNotNull { it.hostAddress }
            }.getOrDefault(emptyList())
            return candidates.firstOrNull()
        }

        private const val FORM_PAGE = """<!doctype html>
<html lang="zh-CN"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>添加直播源</title>
<style>
*{box-sizing:border-box}
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
background:#0a0e14;color:#e8eef9;font:16px/1.5 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;padding:20px}
.card{width:100%;max-width:520px;background:#111b2e;border:1px solid #1f2c42;border-radius:18px;padding:24px}
h1{margin:0 0 6px;font-size:20px}
.tip{margin:0 0 18px;color:#8fa3bf;font-size:13px}
textarea{width:100%;min-height:92px;padding:14px;border-radius:12px;border:1px solid #1f2c42;
background:#0a0e14;color:#e8eef9;font-size:15px;font-family:inherit;resize:vertical;outline:none}
textarea:focus{border-color:#3b82f6}
button{margin-top:14px;width:100%;padding:14px;border:0;border-radius:12px;background:#3b82f6;
color:#fff;font-size:16px;font-weight:600}
button:active{background:#1d4ed8}
.hint{margin:12px 0 0;color:#5c6b82;font-size:12px}
</style></head>
<body>
<div class="card">
  <h1>添加直播源</h1>
  <p class="tip">把 M3U / TXT 地址粘贴到下面，发送后电视上会显示它，按「添加」开始校验。</p>
  <form method="post" action="/submit" autocomplete="off">
    <textarea name="url" rows="3" inputmode="url" autofocus
      placeholder="http://192.168.31.169:10000/iptv.m3u"></textarea>
    <button type="submit">发送到电视</button>
  </form>
  <p class="hint">手机和电视需要在同一个 Wi-Fi 下</p>
</div>
</body></html>"""

        private fun page(title: String, message: String, ok: Boolean): String {
            val accent = if (ok) "#34d399" else "#ef4444"
            val mark = if (ok) "✓" else "!"
            return """<!doctype html>
<html lang="zh-CN"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>$title</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
background:#0a0e14;color:#e8eef9;font:16px/1.6 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;padding:20px}
.card{width:100%;max-width:460px;background:#111b2e;border:1px solid #1f2c42;border-radius:18px;
padding:28px;text-align:center}
.mark{width:56px;height:56px;line-height:56px;border-radius:50%;margin:0 auto 16px;
background:$accent;color:#0a0e14;font-size:30px;font-weight:700}
h1{margin:0 0 8px;font-size:19px}
p{margin:0;color:#8fa3bf;font-size:14px}
a{display:inline-block;margin-top:22px;padding:12px 22px;border-radius:12px;
background:#1a2740;color:#e8eef9;text-decoration:none;font-size:15px}
</style></head>
<body>
<div class="card">
  <div class="mark">$mark</div>
  <h1>$title</h1>
  <p>$message</p>
  <a href="/">再发一个</a>
</div>
</body></html>"""
        }
    }
}
