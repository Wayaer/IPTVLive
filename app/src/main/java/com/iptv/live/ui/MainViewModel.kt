package com.iptv.live.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.iptv.live.BuildConfig
import com.iptv.live.data.model.Channel
import com.iptv.live.data.model.PlaylistSource
import com.iptv.live.data.model.SourceType
import com.iptv.live.data.repo.PlaylistFetcher
import com.iptv.live.data.repo.SourceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.net.URI

/**
 * 全局状态：直播源列表 + 当前源的频道 + 分组筛选。
 *
 * 频道不落盘，只放在内存里，切换源时重新拉取。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SourceStore(app)
    private val fetcher = PlaylistFetcher(app)

    val sources: StateFlow<List<PlaylistSource>> = store.sources.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val activeId: StateFlow<String?> = store.activeId.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels.asStateFlow()

    private val _groups = MutableStateFlow<List<String>>(emptyList())
    val groups: StateFlow<List<String>> = _groups.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** DataStore 已经读出第一次数据；在此之前 sources 的空列表不代表「用户没配源」 */
    private val _bootstrapped = MutableStateFlow(false)
    val bootstrapped: StateFlow<Boolean> = _bootstrapped.asStateFlow()

    init {
        viewModelScope.launch {
            val all = store.sources.first()
            _bootstrapped.value = true
            if (all.isEmpty()) {
                // 仅渠道自带默认源时才预置；其他渠道首次启动停在设置页
                val preset = BuildConfig.DEFAULT_SOURCE_URL
                if (preset.isNotBlank()) addRemoteSource(preset)
                return@launch
            }

            // 恢复上次使用的源；记录丢失时退回第一个，避免有源却停在空播放页
            val id = store.activeId.first()
            val current = id?.let { target -> all.firstOrNull { it.id == target } }
                ?: all.firstOrNull()
            current?.let { refresh(it) }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    /** 拉取并解析指定直播源 */
    fun refresh(source: PlaylistSource) {
        viewModelScope.launch {
            _loading.value = true
            _message.value = null
            fetcher.fetch(source)
                .onSuccess { result ->
                    _channels.value = result.channels
                    _groups.value = result.channels.map { it.group }.distinct()
                    // 记录刷新结果，用于源列表展示
                    store.upsert(
                        source.copy(
                            lastRefresh = System.currentTimeMillis(),
                            channelCount = result.channels.size,
                        )
                    )
                    store.setActive(source.id)
                    _loading.value = false
                }
                .onFailure { e ->
                    _channels.value = emptyList()
                    _groups.value = emptyList()
                    _loading.value = false
                    _message.value = e.message ?: "加载直播源失败"
                }
        }
    }

    /**
     * 添加远程直播源并立即验证可用性。
     * 解析失败不会写入列表，避免留下坏数据。
     */
    fun addRemoteSource(url: String) {
        val trimmed = url.trim()
        if (trimmed.isBlank()) {
            _message.value = "请输入直播源地址"
            return
        }
        viewModelScope.launch {
            _loading.value = true
            val draft = PlaylistSource(
                id = newId(trimmed),
                name = guessName(trimmed),
                location = trimmed,
                type = SourceType.REMOTE,
            )
            fetcher.fetch(draft)
                .onSuccess { result ->
                    val saved = draft.copy(
                        lastRefresh = System.currentTimeMillis(),
                        channelCount = result.channels.size,
                    )
                    store.upsert(saved)
                    store.setActive(saved.id)
                    _channels.value = result.channels
                    _groups.value = result.channels.map { it.group }.distinct()
                    _loading.value = false
                    _message.value = "已添加，共 ${result.channels.size} 个频道"
                }
                .onFailure { e ->
                    _loading.value = false
                    _message.value = e.message ?: "解析失败，请检查地址"
                }
        }
    }

    fun removeSource(source: PlaylistSource) {
        viewModelScope.launch {
            store.remove(source.id)
            if (store.activeId.first() == null || store.activeId.first() == source.id) {
                _channels.value = emptyList()
                _groups.value = emptyList()
            }
        }
    }

    fun switchTo(source: PlaylistSource) {
        refresh(source)
    }

    // ---------------------------------------------------------------- 工具

    private fun newId(location: String): String =
        "src-${System.currentTimeMillis().toString(36)}-${location.hashCode().toUInt().toString(16)}"

    /** 从地址里猜个像样的名字：域名 + 文件名 */
    private fun guessName(url: String): String {
        val cleaned = if (url.contains("://")) url else "http://$url"
        return runCatching {
            val uri = URI(cleaned)
            val host = uri.host?.removePrefix("www.") ?: return@runCatching "直播源"
            val file = uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            if (file != null) "$host/$file" else host
        }.getOrDefault("直播源")
    }
}
