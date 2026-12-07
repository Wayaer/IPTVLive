package com.iptv.live.data.parser

import com.iptv.live.data.model.Channel
import java.net.URI

/**
 * 解析结果。
 *
 * @param channels  解析出的频道（已按播放地址去重）
 * @param warnings  非致命问题，可在界面提示
 */
data class ParseResult(
    val channels: List<Channel> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = channels.isEmpty()
}

/**
 * M3U / M3U8 / TXT 播放列表解析器。
 *
 * 支持两种主流格式：
 * 1. M3U：`#EXTINF:-1 tvg-logo="..." group-title="...",频道名` + 下一行地址
 * 2. TXT：`分组名,#genre#` 开头，随后每行 `频道名,地址`
 *
 * 解析失败不抛异常，通过 [ParseResult.warnings] 反馈。
 */
object PlaylistParser {

    private const val MAX_CHANNELS = 20_000

    /** 可识别的播放协议 */
    private val SCHEMES = setOf(
        "http", "https", "rtmp", "rtmps", "rtsp", "rtsps",
        "rtp", "udp", "file", "mms", "mmsh",
    )

    /** 属性提取：key="value" / key='value' / key=value */
    private val ATTR_REGEX = Regex(
        """([A-Za-z0-9_\-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"',]+))"""
    )

    fun parse(raw: String, baseUrl: String? = null): ParseResult {
        val text = normalize(raw)
        if (text.isBlank()) {
            return ParseResult(warnings = listOf("内容为空"))
        }

        // HLS 媒体播放列表（码率清单）不是频道列表，单独提示
        if (text.contains("#EXT-X-STREAM-INF", true) ||
            text.contains("#EXT-X-TARGETDURATION", true)
        ) {
            return ParseResult(
                warnings = listOf("这是一个视频流地址（HLS 媒体列表），不是直播源列表。请填写包含多个频道的 M3U 链接。")
            )
        }

        val channels = when {
            text.contains("#EXTINF", true) -> parseM3u(text, baseUrl)
            text.contains("#genre#", true) -> parseTxt(text, baseUrl)
            // 没有任何标记时按 TXT 兜底，能救回一部分不规范的手写列表
            else -> parseTxt(text, baseUrl)
        }

        val warnings = buildList {
            if (channels.isEmpty()) add("没有解析到任何频道，请检查文件格式")
            if (channels.size >= MAX_CHANNELS) add("频道数已达上限 $MAX_CHANNELS，其余已忽略")
        }
        return ParseResult(channels, warnings)
    }

    // ---------------------------------------------------------------- M3U

    private fun parseM3u(text: String, baseUrl: String?): List<Channel> {
        // LinkedHashMap 以播放地址为 key，天然去重且保持原顺序
        val out = LinkedHashMap<String, Channel>()
        var pending: Pending? = null
        var group = Channel.UNGROUPED
        var headers: MutableMap<String, String> = mutableMapOf()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF:", true) -> {
                    val (attrs, title) = splitExtInf(line)
                    pending = Pending(
                        name = title.ifBlank { "未命名频道" },
                        logo = attrOf(attrs, "tvg-logo"),
                        tvgId = attrOf(attrs, "tvg-id"),
                        group = attrOf(attrs, "group-title"),
                    )
                    headers = mutableMapOf()
                }

                line.startsWith("#EXTGRP:", true) -> {
                    group = line.substringAfter(':').trim().ifBlank { group }
                }

                line.startsWith("#EXTVLCOPT:", true) -> {
                    val opt = line.substringAfter(':').trim()
                    val eq = opt.indexOf('=')
                    if (eq > 0) {
                        headers[opt.substring(0, eq).trim()] = opt.substring(eq + 1).trim()
                    }
                }

                // 其它 # 指令（#EXTM3U、#PLAYLIST、#EXTVLCOPT 变体等）忽略
                line.startsWith("#") -> Unit

                else -> {
                    val url = resolveUrl(line, baseUrl)
                    if (url == null) {
                        pending = null
                        headers = mutableMapOf()
                        continue
                    }
                    val info = pending
                    val chGroup = info?.group?.ifBlank { group } ?: group
                    val name = info?.name ?: guessName(url)
                    out.putIfAbsent(
                        url,
                        Channel(
                            id = Channel.makeId(chGroup, name, url),
                            name = name,
                            url = url,
                            logo = info?.logo.orEmpty(),
                            group = chGroup,
                            tvgId = info?.tvgId.orEmpty(),
                            headers = if (headers.isEmpty()) emptyMap() else headers.toMap(),
                        )
                    )
                    if (out.size >= MAX_CHANNELS) return out.values.toList()
                    pending = null
                    headers = mutableMapOf()
                }
            }
        }
        return out.values.toList()
    }

    /**
     * 拆出 `#EXTINF:` 后的属性段与显示名。
     * 名称取「最后一个引号之后的首个逗号」右侧，避免属性值里含逗号时被截断。
     */
    private fun splitExtInf(line: String): Pair<String, String> {
        val body = line.substringAfter(':', "")
        val lastQuote = maxOf(body.lastIndexOf('"'), body.lastIndexOf('\''))
        val from = if (lastQuote >= 0) lastQuote + 1 else 0
        val comma = body.indexOf(',', from)
        return if (comma >= 0) {
            body.substring(0, comma) to body.substring(comma + 1).trim()
        } else {
            body to ""
        }
    }

    private fun attrOf(attrs: String, key: String): String {
        ATTR_REGEX.findAll(attrs).forEach { m ->
            if (m.groupValues[1].equals(key, ignoreCase = true)) {
                return m.groupValues[2].ifEmpty {
                    m.groupValues[3].ifEmpty { m.groupValues[4] }
                }
            }
        }
        return ""
    }

    // ---------------------------------------------------------------- TXT

    private fun parseTxt(text: String, baseUrl: String?): List<Channel> {
        val out = LinkedHashMap<String, Channel>()
        var group = Channel.UNGROUPED

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", true)) continue

            // 分组行：`分组名,#genre#`
            if (line.endsWith("#genre#", ignoreCase = true)) {
                group = line.substringBeforeLast(',').trim().ifBlank { Channel.UNGROUPED }
                continue
            }

            // 注释行
            if (line.startsWith("//") || line.startsWith("#")) continue

            val comma = line.indexOf(',')
            if (comma <= 0) continue

            val name = line.substring(0, comma).trim()
            // 一行可能带多条线路，用 # 分隔，只取第一条
            val address = line.substring(comma + 1).trim().substringBefore('#')
            if (name.isEmpty() || address.isEmpty()) continue

            val url = resolveUrl(address, baseUrl) ?: continue
            out.putIfAbsent(
                url,
                Channel(
                    id = Channel.makeId(group, name, url),
                    name = name,
                    url = url,
                    group = group,
                )
            )
            if (out.size >= MAX_CHANNELS) return out.values.toList()
        }
        return out.values.toList()
    }

    // ---------------------------------------------------------------- 工具

    /** 去掉 BOM、统一换行符 */
    private fun normalize(raw: String): String =
        raw.replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

    /** 补全相对路径；协议不在白名单内则返回 null */
    private fun resolveUrl(raw: String, baseUrl: String?): String? {
        var u = raw.trim()
        if (u.isEmpty()) return null
        // 去掉引号和行尾杂字符
        u = u.trim('"', '\'', ' ', ',')

        val schemeEnd = u.indexOf("://")
        if (schemeEnd > 0) {
            val scheme = u.substring(0, schemeEnd).lowercase()
            return if (scheme in SCHEMES) u else null
        }

        // 相对路径：需要 base
        val base = baseUrl?.takeIf { it.contains("://") } ?: return null
        return try {
            URI(base).resolve(u).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun guessName(url: String): String =
        url.substringAfterLast('/').substringBefore('?').ifBlank { url }

    private data class Pending(
        val name: String,
        val logo: String,
        val tvgId: String,
        val group: String,
    )
}
