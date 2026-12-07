package com.iptv.live.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用真实 IPTV 源（udpxy 组播转 HTTP，357 个频道）做端到端解析验证。
 */
class RealSourceParseTest {

    private fun loadSample(): String =
        javaClass.classLoader!!.getResourceAsStream("iptv_sample.m3u")!!
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

    @Test
    fun `真实源全部频道都能解析出来`() {
        val result = PlaylistParser.parse(
            loadSample(),
            "http://192.168.31.169:10000/iptv.m3u",
        )

        assertEquals(357, result.channels.size)
        assertTrue(result.warnings.isEmpty())

        // 抽查几个已知频道
        val cctv1 = result.channels.first { it.name == "CCTV1" }
        assertEquals("央视", cctv1.group)
        assertEquals("http://192.168.31.1:10000/udp/239.94.0.31:5140", cctv1.url)

        val cctv5plus = result.channels.first { it.name == "CCTV5+体育赛事" }
        assertEquals("央视", cctv5plus.group)

        val k4 = result.channels.first { it.name == "4K超清1" }
        assertEquals("超清4K", k4.group)
    }

    @Test
    fun `分组数量与源一致`() {
        val result = PlaylistParser.parse(loadSample())

        val groups = result.channels.map { it.group }.distinct()
        // 源里共 14 个分组
        assertEquals(14, groups.size)
        assertTrue(groups.contains("央视"))
        assertTrue(groups.contains("卫视"))
        assertTrue(groups.contains("超清4K"))
        assertTrue(groups.contains("成都台"))
    }

    @Test
    fun `所有频道地址都是可播放的 http 地址且无重复`() {
        val result = PlaylistParser.parse(loadSample())

        assertTrue(result.channels.all { it.url.startsWith("http://") })
        // 解析器按地址去重，去重后数量应与频道数相等
        assertEquals(result.channels.size, result.channels.map { it.url }.distinct().size)
        // 每个频道都有非空名称和分组
        assertTrue(result.channels.all { it.name.isNotBlank() })
        assertTrue(result.channels.all { it.group.isNotBlank() })
    }
}
