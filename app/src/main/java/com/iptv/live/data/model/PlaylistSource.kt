package com.iptv.live.data.model

/** 直播源类型 */
enum class SourceType {
    /** 远程地址，http(s):// 开头的 m3u/txt 链接 */
    REMOTE,

    /** 本地文件，用户从设备存储里选的 .m3u / .txt */
    LOCAL,
}

/**
 * 一个直播源（M3U / TXT 播放列表）。
 *
 * @param id          本地生成的唯一标识
 * @param name        用户可见名称（导入时默认取文件名或域名）
 * @param location    远程 URL 或本地文件绝对路径
 * @param type        远程 / 本地
 * @param lastRefresh 上次成功拉取的时间戳（毫秒），0 表示从未成功
 * @param channelCount 上次拉取到的频道数，仅用于界面展示
 */
data class PlaylistSource(
    val id: String,
    val name: String,
    val location: String,
    val type: SourceType,
    val lastRefresh: Long = 0L,
    val channelCount: Int = 0,
) {
    val isRemote: Boolean get() = type == SourceType.REMOTE
}
