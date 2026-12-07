package com.iptv.live.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistParserTest {

    @Test
    fun `解析标准 M3U 的属性与分组`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="http://a.com/1.png" group-title="央视",CCTV-1 综合
            http://a.com/live/1.m3u8
            #EXTINF:-1 group-title="卫视",湖南卫视
            http://a.com/live/2.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u)

        assertEquals(2, result.channels.size)
        assertEquals("CCTV-1 综合", result.channels[0].name)
        assertEquals("央视", result.channels[0].group)
        assertEquals("http://a.com/1.png", result.channels[0].logo)
        assertEquals("cctv1", result.channels[0].tvgId)
        assertEquals("卫视", result.channels[1].group)
    }

    /** udpxy 组播转 HTTP 的源：无后缀、无台标 */
    @Test
    fun `解析 udpxy 形式地址`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="央视",CCTV1
            http://192.168.31.1:10000/udp/239.94.0.31:5140
            #EXTINF:-1 group-title="超清4K",4K超清1
            http://192.168.31.1:10000/udp/239.94.0.21:5140
        """.trimIndent()

        val result = PlaylistParser.parse(m3u, "http://192.168.31.169:10000/iptv.m3u")

        assertEquals(2, result.channels.size)
        assertEquals("CCTV1", result.channels[0].name)
        assertEquals("http://192.168.31.1:10000/udp/239.94.0.31:5140", result.channels[0].url)
        assertEquals("超清4K", result.channels[1].group)
    }

    @Test
    fun `解析 TXT 的 genre 分组`() {
        val txt = """
            央视频道,#genre#
            CCTV-1,http://a.com/1.m3u8
            CCTV-2,http://a.com/2.m3u8
            卫视频道,#genre#
            湖南卫视,http://a.com/3.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(txt)

        assertEquals(3, result.channels.size)
        assertEquals("央视频道", result.channels[0].group)
        assertEquals("CCTV-1", result.channels[0].name)
        assertEquals("卫视频道", result.channels[2].group)
    }

    @Test
    fun `相对路径按源地址补全`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="测试",频道A
            streams/a.m3u8
            #EXTINF:-1 group-title="测试",频道B
            /root/b.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u, "http://example.com/list/iptv.m3u")

        assertEquals("http://example.com/list/streams/a.m3u8", result.channels[0].url)
        assertEquals("http://example.com/root/b.m3u8", result.channels[1].url)
    }

    @Test
    fun `相同播放地址只保留一条`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="A",频道1
            http://a.com/same.m3u8
            #EXTINF:-1 group-title="A",频道1 重复
            http://a.com/same.m3u8
            #EXTINF:-1 group-title="A",频道2
            http://a.com/other.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u)

        assertEquals(2, result.channels.size)
    }

    @Test
    fun `EXTGRP 作用于后续频道`() {
        val m3u = """
            #EXTM3U
            #EXTGRP:纪录片
            #EXTINF:-1,频道X
            http://a.com/x.m3u8
            #EXTINF:-1,频道Y
            http://a.com/y.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u)

        assertEquals("纪录片", result.channels[0].group)
        assertEquals("纪录片", result.channels[1].group)
    }

    @Test
    fun `属性值内含逗号时名称不被截断`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="A,B" group-title="测试",真正的名称
            http://a.com/z.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u)

        assertEquals("真正的名称", result.channels[0].name)
    }

    @Test
    fun `HLS 媒体列表应被拒绝而不是当成频道`() {
        val hls = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXT-X-STREAM-INF:BANDWIDTH=800000
            720p/index.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(hls, "http://a.com/master.m3u8")

        assertTrue(result.channels.isEmpty())
        assertTrue(result.warnings.first().contains("视频流地址"))
    }

    @Test
    fun `EXTVLCOPT 的请求头被带到频道上`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="测试",需要 UA 的频道
            #EXTVLCOPT:http-user-agent=CustomPlayer/1.0
            #EXTVLCOPT:http-referrer=http://ref.com
            http://a.com/need-ua.m3u8
        """.trimIndent()

        val result = PlaylistParser.parse(m3u)

        assertEquals("CustomPlayer/1.0", result.channels[0].headers["http-user-agent"])
        assertEquals("http://ref.com", result.channels[0].headers["http-referrer"])
    }

    @Test
    fun `空内容返回警告而非崩溃`() {
        val result = PlaylistParser.parse("   ")
        assertTrue(result.channels.isEmpty())
        assertTrue(result.warnings.isNotEmpty())
    }
}
