package com.iptv.live.data.model

/**
 * 一个直播频道。
 *
 * @param id      稳定唯一标识（由分组 + 名称 + 地址推导），用于 Compose 列表 key
 * @param name    频道显示名
 * @param url     实际播放地址（可能已做相对路径补全）
 * @param logo    台标图片地址，可能为空
 * @param group   所属分组，解析不到时归入「未分组」
 * @param tvgId   M3U 的 tvg-id，部分源用于节目单匹配
 * @param headers 由 #EXTVLCOPT 解析出的请求头（User-Agent / Referer 等）
 */
data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = UNGROUPED,
    val tvgId: String = "",
    val headers: Map<String, String> = emptyMap(),
) {
    companion object {
        const val UNGROUPED = "未分组"

        fun makeId(group: String, name: String, url: String): String =
            "$group\u0001$name\u0001$url".hashCode().toUInt().toString(16)
    }
}
