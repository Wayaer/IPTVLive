package com.iptv.live.ui.tv

import com.iptv.live.data.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * TV 端换台顺序的纯逻辑测试。
 *
 * 上下键走的是 [flattenChannels] 摊平后的列表，这里把它要保证的两点固定下来：
 * 1. 分类内部保持节目单原始顺序
 * 2. 分类之间按节目单里分类首次出现的顺序首尾相接（第一个分类播完接第二个分类）
 */
class TvOrderTest {

    private fun ch(name: String, group: String) = Channel(
        id = Channel.makeId(group, name, "http://x/$name"),
        name = name,
        url = "http://x/$name",
        group = group,
    )

    private val channels = listOf(
        ch("CCTV1", "央视"),
        ch("CCTV2", "央视"),
        ch("湖南卫视", "卫视"),
        ch("浙江卫视", "卫视"),
        ch("CCTV5", "央视"),   // 故意让「央视」在列表里不连续，验证稳定分组
        ch("凤凰中文", "港澳台"),
    )
    private val groups = listOf("央视", "卫视", "港澳台")

    @Test
    fun `flatten keeps category order and inner order`() {
        val flat = flattenChannels(channels, groups)
        assertEquals(
            listOf("CCTV1", "CCTV2", "CCTV5", "湖南卫视", "浙江卫视", "凤凰中文"),
            flat.map { it.name },
        )
    }

    @Test
    fun `default channel is first of first category not first of source`() {
        val flat = flattenChannels(channels, groups)
        // 源里第一个恰好也是第一个分类的第一个，换成乱序源再验一次
        val messy = listOf(
            ch("湖南卫视", "卫视"),
            ch("CCTV1", "央视"),
            ch("浙江卫视", "卫视"),
            ch("CCTV2", "央视"),
        )
        val flatMessy = flattenChannels(messy, listOf("央视", "卫视"))
        assertEquals("CCTV1", flatMessy.first().name)
        assertEquals(4, flatMessy.size)
        assertEquals(flat.size, channels.size)
    }

    @Test
    fun `next from last channel of a category goes to first of next category`() {
        val flat = flattenChannels(channels, groups)
        val indexOfCctv5 = flat.indexOfFirst { it.name == "CCTV5" }
        val next = flat[(indexOfCctv5 + 1) % flat.size]
        assertEquals("湖南卫视", next.name)
        assertEquals("卫视", next.group)
    }

    @Test
    fun `last channel wraps back to the first`() {
        val flat = flattenChannels(channels, groups)
        val last = flat.lastIndex
        val next = flat[(last + 1) % flat.size]
        assertEquals("CCTV1", next.name)
    }

    @Test
    fun `unknown group is pushed to the end and never dropped`() {
        val withOrphan = channels + ch("神秘频道", "未在分组表中的分类")
        val flat = flattenChannels(withOrphan, groups)
        assertEquals(withOrphan.size, flat.size)
        assertEquals("神秘频道", flat.last().name)
    }

    @Test
    fun `empty input yields empty list`() {
        assertEquals(emptyList<Channel>(), flattenChannels(emptyList(), emptyList()))
    }
}
