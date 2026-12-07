package com.iptv.live

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import com.iptv.live.data.model.Channel
import com.iptv.live.player.LivePlayerController
import com.iptv.live.ui.MainViewModel
import com.iptv.live.ui.sources.SourcesScreen
import com.iptv.live.ui.theme.AppTheme
import com.iptv.live.ui.tv.TvPlayerScreen
import com.iptv.live.ui.tv.flattenChannels

class MainActivity : ComponentActivity() {

    /** 遥控器菜单键：系统可能先消费它，所以在 Activity 层拦一次再通知界面 */
    val openSettingsSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MENU) {
            openSettingsSignal.tryEmit(Unit)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 播放时保持屏幕常亮
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // 手机和电视都是打开即整屏播放：手机需要转横屏，电视本来就是横屏
        val isTvDevice = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

        setContent {
            AppTheme {
                AppRoot(isTvDevice = isTvDevice)
            }
        }
    }
}

@Composable
private fun AppRoot(isTvDevice: Boolean) {
    val vm: MainViewModel = viewModel()
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    val mainActivity = context as? MainActivity

    val sources by vm.sources.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val bootstrapped by vm.bootstrapped.collectAsStateWithLifecycle()

    // 只有「播放」和「设置」两页。设置页可以从菜单键进入；
    // 没有配置任何源时只能停在设置页，不展示播放画面。
    var settingsOpen by remember { mutableStateOf(false) }
    val noSource = bootstrapped && sources.isEmpty()
    val showSources = noSource || settingsOpen
    // 当前选中/正在播放的频道
    var currentChannelId by rememberSaveable { mutableStateOf<String?>(null) }

    // 调试用自测入口（仅 Debug 构建生效，避免影响正常使用）
    val debugIntent = remember { activity?.intent }
    val debugCh = remember {
        if (BuildConfig.DEBUG) debugIntent?.getIntExtra("ch", -1) ?: -1 else -1
    }
    val debugPicker = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("picker", false) == true
    }
    val debugSources = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("sources", false) == true
    }
    val debugUrlDialog = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("urldialog", false) == true
    }
    val debugDeleteDialog = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("deldialog", false) == true
    }
    val debugQrDialog = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("qrdialog", false) == true
    }
    val debugPause = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("pausetest", false) == true
    }
    val debugSwipe = remember {
        BuildConfig.DEBUG && debugIntent?.getBooleanExtra("swipetest", false) == true
    }
    // 调试：--ez backtest true --ei backtimes N 走真实返回链路（MIUI 禁止 adb 注入按键）
    LaunchedEffect(Unit) {
        if (!BuildConfig.DEBUG) return@LaunchedEffect
        val d = debugIntent ?: return@LaunchedEffect
        if (!d.getBooleanExtra("backtest", false)) return@LaunchedEffect
        val times = d.getIntExtra("backtimes", 1)
        kotlinx.coroutines.delay(6_000)
        repeat(times) {
            (context as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
            kotlinx.coroutines.delay(1_200)
        }
    }
    LaunchedEffect(debugSources) {
        if (debugSources) settingsOpen = true
    }

    // 遥控器菜单键（KEYCODE_MENU）直达设置页
    LaunchedEffect(mainActivity) {
        mainActivity?.openSettingsSignal?.collect { settingsOpen = true }
    }

    // 整屏沉浸：播放页和设置页都保持全屏，隐藏状态栏 / 导航栏
    val rootView = LocalView.current
    DisposableEffect(Unit) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, rootView) }
        bars?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    // 手机：整屏播放必须是横屏，进应用就锁定（电视本来就是横屏，不用管）
    if (!isTvDevice) {
        DisposableEffect(Unit) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { }
        }
    }

    // 播放器实例挂在根节点：进设置页再回来不复位
    val controller = remember { LivePlayerController(context) }
    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }

    val activeSource = sources.firstOrNull { it.id == activeId }

    // 按分类顺序摊平的完整列表，上下键按这个顺序换台
    val tvFlat = remember(channels, groups) { flattenChannels(channels, groups) }
    val tvChannel = remember(tvFlat, currentChannelId) {
        tvFlat.firstOrNull { it.id == currentChannelId }
    }

    // 一次性提示
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.clearMessage()
        }
    }

    // 进应用即播第一个分类的第一个频道；源刷新后原频道不在了也回到第一个
    LaunchedEffect(tvFlat, noSource) {
        if (noSource || tvFlat.isEmpty()) return@LaunchedEffect
        val current = currentChannelId
        if (current == null || tvFlat.none { it.id == current }) {
            val first = tvFlat.getOrNull(debugCh) ?: tvFlat.first()
            currentChannelId = first.id
            controller.play(first.url, first.headers)
        }
    }

    val playChannel: (Channel) -> Unit = { ch: Channel ->
        currentChannelId = ch.id
        controller.play(ch.url, ch.headers)
    }

    // 调试自测：--ez switest true 定时自动换台，验证 MP2 解码器 flush / 重建是否正常
    LaunchedEffect(tvFlat) {
        val enabled = BuildConfig.DEBUG && debugIntent?.getBooleanExtra("switest", false) == true
        if (!enabled || tvFlat.size < 4) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(8_000)
            val next = tvFlat[(tvFlat.indexOfFirst { it.id == currentChannelId } + 1)
                .coerceIn(0, tvFlat.lastIndex)]
            playChannel(next)
        }
    }

    if (showSources) {
        SourcesScreen(
            sources = sources,
            activeId = activeId,
            loading = loading,
            // 无源时没有播放页可回，返回键直接退出应用，避免卡在死胡同
            onBack = {
                if (noSource) activity?.finish() else settingsOpen = false
            },
            onAddUrl = vm::addRemoteSource,
            onSwitch = { vm.switchTo(it) },
            onRemove = { vm.removeSource(it) },
            debugUrlDialog = debugUrlDialog,
            debugDeleteDialog = debugDeleteDialog,
            debugQrDialog = debugQrDialog,
        )
    } else {
        TvPlayerScreen(
            channels = channels,
            groups = groups,
            currentChannel = tvChannel,
            controller = controller,
            onPlay = playChannel,
            onOpenSources = { settingsOpen = true },
            onExit = { activity?.finish() },
            // 手机没有遥控器，走触屏：点右侧 1/3 唤出选台面板，点其余位置暂停 / 继续
            touchMode = !isTvDevice,
            // 只有整屏播放这一层，返回统一是「连按两次才退出」
            confirmExit = true,
            debugOpenPicker = debugPicker,
            debugPause = debugPause,
            debugSwipe = debugSwipe,
            // 拉源期间频道为空是正常的，播放页据此区分「正在加载」和「真的没频道」；
            // DataStore 首次读完之前也按加载中处理，避免空源提示闪一下
            sourceLoading = loading || !bootstrapped,
        )
    }
}
