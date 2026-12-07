package com.iptv.live.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.iptv.live.data.model.PlaylistSource
import com.iptv.live.data.model.SourceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.sourceDataStore: DataStore<Preferences> by preferencesDataStore(name = "iptv_sources")

/**
 * 直播源的本地存储。
 *
 * 只存源自身的元信息（名称、地址、刷新时间、上次频道数），
 * 频道列表每次使用时重新拉取，避免把上万条频道写进磁盘。
 */
class SourceStore(private val context: Context) {

    private val keySources = stringPreferencesKey("sources")
    private val keyActiveId = stringPreferencesKey("active_id")

    /** 全部直播源，按添加顺序 */
    val sources: Flow<List<PlaylistSource>> =
        context.sourceDataStore.data.map { decode(it[keySources]) }

    /** 当前选中的直播源 id */
    val activeId: Flow<String?> =
        context.sourceDataStore.data.map { it[keyActiveId] }

    suspend fun upsert(source: PlaylistSource) {
        context.sourceDataStore.edit { prefs ->
            val list = decode(prefs[keySources]).toMutableList()
            val index = list.indexOfFirst { it.id == source.id }
            if (index >= 0) list[index] = source else list.add(source)
            prefs[keySources] = encode(list)
        }
    }

    suspend fun remove(id: String) {
        context.sourceDataStore.edit { prefs ->
            val list = decode(prefs[keySources]).filterNot { it.id == id }
            prefs[keySources] = encode(list)
            if (prefs[keyActiveId] == id) prefs.remove(keyActiveId)
        }
    }

    suspend fun setActive(id: String?) {
        context.sourceDataStore.edit { prefs ->
            if (id == null) prefs.remove(keyActiveId) else prefs[keyActiveId] = id
        }
    }

    // ---------------------------------------------------------------- 编解码

    private fun decode(raw: String?): List<PlaylistSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val location = o.optString("location")
                if (location.isBlank()) return@mapNotNull null
                PlaylistSource(
                    id = o.optString("id", location.hashCode().toString()),
                    name = o.optString("name", "未命名源"),
                    location = location,
                    type = runCatching {
                        SourceType.valueOf(o.optString("type"))
                    }.getOrDefault(SourceType.REMOTE),
                    lastRefresh = o.optLong("lastRefresh", 0L),
                    channelCount = o.optInt("channelCount", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encode(list: List<PlaylistSource>): String {
        val array = JSONArray()
        list.forEach { s ->
            array.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("location", s.location)
                    put("type", s.type.name)
                    put("lastRefresh", s.lastRefresh)
                    put("channelCount", s.channelCount)
                }
            )
        }
        return array.toString()
    }
}
