package com.iptv.live.ui.tv

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.iptv.live.data.model.Channel
import com.iptv.live.player.LivePlayerController
import com.iptv.live.ui.components.VideoSurface
import com.iptv.live.ui.theme.AppColors
import kotlinx.coroutines.delay

/**
 * 把所有频道按分类顺序摊平：分类一的所有频道 → 分类二的所有频道 ……
 *
 * TV 端上下键就按这个顺序换台，跨分类自动接上。
 */
fun flattenChannels(channels: List<Channel>, groups: List<String>): List<Channel> {
    if (channels.isEmpty()) return emptyList()
    val order = groups.withIndex().associate { (i, g) -> g to i }
    // sortedBy 是稳定排序，同分类内保持节目单原始顺序
    return channels.sortedBy { order[it.group] ?: Int.MAX_VALUE }
}

/**
 * TV 端主界面：整屏播放。
 *
 * 遥控操作：
 * - 上 / 下：按「分类顺序摊平」的列表换台
 * - 右：弹出选台面板（左频道 / 右分类），确认分类会刷新左侧频道，确认频道即播放
 * - 菜单键：无论播放中还是选台弹窗里，都直接打开设置页
 * - 弹窗内左键：从分类列退回频道列，再按一次收起弹窗；右键可移到右上角「⚙ 设置」
 * - OK：暂停 / 继续（出错时是重试）
 * - 左下角信息块：任何按键后亮起，4 秒无操作自动淡出；选台面板打开时收起
 * - 返回：弹窗打开时先关弹窗；没有弹窗时按 [confirmExit] 决定——true 是先提示「再按一次退出」，
 *   2.5 秒内再按一次才退出；false 是直接调 [onExit]（手机全屏用它回手机首页）
 *
 * 手机全屏复用同一套界面（touchMode = true）：点右侧 1/3 唤出面板，点其余位置暂停 / 继续。
 *
 * 按键全部在根节点用 onPreviewKeyEvent 统一处理，界面上不放任何 focusable 元素，
 * 避免 Compose 焦点系统在电视上的不确定性。
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayerScreen(
    channels: List<Channel>,
    groups: List<String>,
    currentChannel: Channel?,
    controller: LivePlayerController,
    onPlay: (Channel) -> Unit,
    onOpenSources: () -> Unit,
    onExit: () -> Unit,
    /** 触屏模式（手机全屏）上额外提供点按 / 侧滑操作 */
    touchMode: Boolean = false,
    /** 退出前要求二次确认：按一次返回先提示，再按一次才退出（电视上防误触） */
    confirmExit: Boolean = false,
    /** 仅调试自测用：启动即展开选台弹窗（真机上无法注入按键时验证布局） */
    debugOpenPicker: Boolean = false,
    /** 仅调试自测用：起播后自动暂停一次，验证中央暂停图标 */
    debugPause: Boolean = false,
    /** 仅调试自测用：起播后按「下滑换台」那条路径切一个台（真机无法注入触摸） */
    debugSwipe: Boolean = false,
    /** 直播源正在拉取：此时频道为空是暂时的，不要提示「没有频道」 */
    sourceLoading: Boolean = false,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val flat = remember(channels, groups) { flattenChannels(channels, groups) }
    val focusRequester = remember { FocusRequester() }

    // 弹窗状态
    var pickerOpen by remember { mutableStateOf(debugOpenPicker) }
    /** 弹窗内焦点列：0 = 左侧频道，1 = 右侧分类 */
    var focusCol by remember { mutableStateOf(0) }
    var catIndex by remember { mutableStateOf(0) }
    var chIndex by remember { mutableStateOf(0) }

    /**
     * 播放 HUD：左下角「分类 / 频道 / 第几个台」信息块。
     *
     * 电视和手机都默认显示，一段时间没操作自动淡出：遥控器按任意键（换台、暂停、开面板）
     * 会重新亮起；手机点屏幕左侧 1/3 也能手动显隐。选台面板打开期间不显示，
     * 因为面板里本来就有频道信息。
     */
    var hudVisible by remember { mutableStateOf(true) }
    /** 每次「有操作」自增，用来把自动收起计时重置 */
    var hudPoke by remember { mutableStateOf(0) }

    /** 无操作多久收起：电视上看一眼台名就够了，手机留长一点方便读 */
    val hudHoldMs = if (touchMode) 10_000L else 4_000L

    /** 有操作就把 HUD 亮出来并重新计时 */
    fun pokeHud() {
        hudVisible = true
        hudPoke++
    }

    /** 「再按一次返回键退出」提示 */
    var exitHintVisible by remember { mutableStateOf(false) }

    /** 手机屏幕小，左上角信息块用紧凑规格；电视保持大字号（3 米外要看清） */
    val hudCompact = touchMode

    val safeCat = if (groups.isEmpty()) 0 else catIndex.coerceIn(0, groups.lastIndex)

    /** 指定分类下的频道；分类越界（比如落在「直播源管理」那一行）时退回全部 */
    fun channelsOf(cat: Int): List<Channel> =
        groups.getOrNull(cat)?.let { g -> channels.filter { it.group == g } } ?: channels

    val previewList = channelsOf(safeCat)

    val chListState = rememberLazyListState()
    val catListState = rememberLazyListState()

    // 进页面即拿焦点，遥控器一按就有反应
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    // 调试：等起播后暂停一下，截图看中央暂停图标（真机无法注入触摸）
    LaunchedEffect(debugPause) {
        if (!debugPause) return@LaunchedEffect
        delay(3_000)
        controller.togglePlayPause()
        pokeHud()
    }

    // 一段时间没有操作就把 HUD 收起来（电视 4 秒、手机 10 秒）。
    // 弹窗开着的时候不计时，关掉弹窗后重新给满一整段。
    LaunchedEffect(hudVisible, hudPoke, pickerOpen, hudHoldMs) {
        if (!hudVisible || pickerOpen) return@LaunchedEffect
        delay(hudHoldMs)
        hudVisible = false
    }

    // 「再按一次返回键退出」提示 2.5 秒后自动消失
    LaunchedEffect(exitHintVisible) {
        if (exitHintVisible) {
            delay(2_500)
            exitHintVisible = false
        }
    }

    /** 返回键：弹窗开着先关弹窗；否则按配置决定是直接退还是二次确认 */
    fun requestExit() {
        if (pickerOpen) {
            pickerOpen = false
            return
        }
        if (!confirmExit) {
            onExit()
            return
        }
        if (exitHintVisible) {
            onExit()
        } else {
            exitHintVisible = true
        }
    }

    // 弹窗打开 / 换分类 / 换频道时，让选中项保持在可视区域
    // （频道和分类数量也作为 key：数据晚到时重新对齐一次，避免列表停在半截）
    LaunchedEffect(pickerOpen, safeCat, chIndex, previewList.size) {
        if (pickerOpen && previewList.isNotEmpty()) {
            chListState.animateScrollToItem(chIndex.coerceIn(0, previewList.lastIndex))
        }
    }
    LaunchedEffect(pickerOpen, safeCat, groups.size) {
        if (pickerOpen && groups.isNotEmpty()) {
            catListState.animateScrollToItem(safeCat.coerceIn(0, groups.lastIndex))
        }
    }

    // 播放页真全屏的窗口处理已上移到 MainActivity（设置页也保持全屏）

    // ------------------------------------------------------------ 按键逻辑

    fun openPicker() {
        if (channels.isEmpty()) {
            // 没有频道时选台面板是空的，打开它毫无意义；直接把用户送到设置页，
            // 否则「源没配 / 源里没频道」的时候手机上根本没有入口添加直播源
            onOpenSources()
            return
        }
        val gi = groups.indexOf(currentChannel?.group).let { if (it >= 0) it else 0 }
        catIndex = gi
        chIndex = channelsOf(gi).indexOfFirst { it.id == currentChannel?.id }
            .let { if (it >= 0) it else 0 }
        focusCol = 0
        pickerOpen = true
        pokeHud()
    }

    fun stepChannel(delta: Int) {
        if (flat.isEmpty()) return
        val cur = flat.indexOfFirst { it.id == currentChannel?.id }
        val nextIndex = if (cur < 0) 0 else (cur + delta + flat.size) % flat.size
        val next = flat[nextIndex]
        if (next.id != currentChannel?.id) onPlay(next)
        pokeHud()
    }

    fun moveInColumn(delta: Int) {
        when (focusCol) {
            1 -> {
                if (groups.isNotEmpty()) {
                    catIndex = (safeCat + delta).coerceIn(0, groups.lastIndex)
                    chIndex = 0
                }
            }
            0 -> {
                if (previewList.isNotEmpty()) {
                    chIndex = (chIndex + delta).coerceIn(0, previewList.lastIndex)
                }
            }
            else -> {
                // 焦点在「设置」上时，上下键回到分类列表，避免卡住动不了
                focusCol = 1
            }
        }
    }

    fun confirmPicker() {
        when (focusCol) {
            1 -> {
                // 分类确认：频道列已同步刷新，焦点交给频道列从头开始
                focusCol = 0
                chIndex = 0
            }
            2 -> {
                pickerOpen = false
                onOpenSources()
            }
            else -> {
                previewList.getOrNull(chIndex)?.let { ch ->
                    if (ch.id != currentChannel?.id) onPlay(ch)
                }
                pickerOpen = false
            }
        }
    }

    fun handlePickerKey(key: Key): Boolean = when (key) {
        Key.DirectionUp -> { moveInColumn(-1); true }
        Key.DirectionDown -> { moveInColumn(1); true }
        Key.DirectionRight -> {
            focusCol = (focusCol + 1).coerceAtMost(2)
            true
        }
        Key.DirectionLeft -> {
            if (focusCol > 0) focusCol-- else pickerOpen = false
            true
        }
        Key.DirectionCenter, Key.Enter -> { confirmPicker(); true }
        Key.Menu -> { pickerOpen = false; onOpenSources(); true }
        Key.Back, Key.Escape -> { pickerOpen = false; true }
        else -> false
    }

    fun handlePlayerKey(key: Key): Boolean = when (key) {
        Key.DirectionUp -> { stepChannel(-1); true }
        Key.DirectionDown -> { stepChannel(1); true }
        Key.DirectionRight -> { openPicker(); true }
        Key.Menu -> { onOpenSources(); true }
        Key.DirectionCenter, Key.Enter -> {
            if (state.error != null) controller.retry() else controller.togglePlayPause()
            true
        }
        Key.Back, Key.Escape -> { requestExit(); true }
        else -> false
    }

    BackHandler { requestExit() }

    // 手势处理放在 pointerInput 里，闭包会「冻住」当时的值；用 rememberUpdatedState
    // 转发到最新一次组合，才能拿到当前频道和播放状态。
    val tapAction by rememberUpdatedState {
        if (controller.state.value.error != null) controller.retry() else controller.togglePlayPause()
        pokeHud()
    }
    val pickerAction by rememberUpdatedState { openPicker() }
    /** 手机点左侧 1/3：手动显隐 HUD，显示时重新计 10 秒 */
    val hudToggleAction by rememberUpdatedState {
        hudVisible = !hudVisible
        if (hudVisible) hudPoke++
    }
    /** 手机上下滑：按摊平顺序换台，一次滑动可以连换多个 */
    val swipeAction: (Int) -> Unit by rememberUpdatedState { delta: Int ->
        stepChannel(delta)
        pokeHud()
    }

    // 调试：走一遍手势换台的路径，截图确认台变了、HUD 也亮着
    LaunchedEffect(debugSwipe) {
        if (!debugSwipe) return@LaunchedEffect
        delay(5_000)
        swipeAction(1)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = if (pickerOpen) handlePickerKey(e.key) else handlePlayerKey(e.key)
                // 电视上任何一次操作都把左下角信息重新亮起来，几秒后再自动收起
                if (handled) pokeHud()
                handled
            }
    ) {
        // ---------------------------------------------------- 视频
        // 触屏：点右侧 1/3 唤出选台面板，点其余位置暂停 / 继续；
        // 另外从右半边往左滑也能唤出（手势习惯保留）
        Box(
            modifier = Modifier
                .fillMaxSize()
                // 触屏三分区：左 1/3 显隐 HUD，中间暂停 / 继续，右 1/3 选台
                .pointerInput(touchMode) {
                    if (!touchMode) return@pointerInput
                    detectTapGestures { offset ->
                        val third = size.width / 3f
                        when {
                            offset.x < third -> hudToggleAction()
                            offset.x > third * 2f -> pickerAction()
                            else -> tapAction()
                        }
                    }
                }
                // 上下滑换台：每滑过约 56dp 换一个，上滑下一个、下滑上一个
                .pointerInput(touchMode, pickerOpen) {
                    if (!touchMode || pickerOpen) return@pointerInput
                    val step = 56.dp.toPx()
                    var acc = 0f
                    var fired = false
                    detectVerticalDragGestures(
                        onDragStart = {
                            acc = 0f
                            fired = false
                        },
                        onDragEnd = { acc = 0f },
                        onVerticalDrag = { _, dy ->
                            // 一次手势只切一个台：滑过头不会连跳好几个频道
                            if (fired) return@detectVerticalDragGestures
                            acc += dy
                            if (acc <= -step) {
                                fired = true
                                swipeAction(1)
                            } else if (acc >= step) {
                                fired = true
                                swipeAction(-1)
                            }
                        },
                    )
                }
                .pointerInput(touchMode) {
                    var startX = 0f
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            startX = offset.x
                            total = 0f
                        },
                        onDragEnd = {
                            // 只在右半边起手、向左滑足够距离才算唤出，避免误触
                            if (touchMode && total < -70f && startX > size.width * 0.5f) {
                                pickerAction()
                            }
                        },
                        onHorizontalDrag = { _, dragAmount -> total += dragAmount },
                    )
                }
        ) {
            VideoSurface(controller = controller, modifier = Modifier.fillMaxSize())
        }

        // 设置入口：电视用遥控器菜单键（MainActivity 里拦截 KEYCODE_MENU），
        // 触屏设备用选台面板里的「⚙ 设置」，屏幕上不再额外挂常驻按钮

        // ---------------------------------------------------- 左下角信息
        // 分类 / 频道名 / 序号合成一块，统一放左下角（用户在左下角看信息更顺）
        // 电视和手机都跟随 HUD 显隐：换台或按键时亮起，几秒后自动淡出；
        // 选台面板打开时收起（面板里已经有频道名，避免两块信息打架）
        AnimatedVisibility(
            visible = hudVisible && !pickerOpen &&
                (channels.isNotEmpty() || sourceLoading),
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = if (hudCompact) 24.dp else 40.dp,
                    bottom = if (hudCompact) 22.dp else 30.dp,
                ),
        ) {
            Column(
                modifier = Modifier
                    // 长频道名不把整块撑到半个屏幕
                    .widthIn(max = if (hudCompact) 260.dp else Dp.Unspecified)
                    .clip(RoundedCornerShape(if (hudCompact) 10.dp else 14.dp))
                    .background(if (hudCompact) Color(0xC7000000) else Color(0xB3000000))
                    .padding(
                        horizontal = if (hudCompact) 13.dp else 22.dp,
                        vertical = if (hudCompact) 9.dp else 14.dp,
                    )
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(if (hudCompact) 6.dp else 8.dp)
                            .background(
                                if (state.isPlaying) AppColors.Success else AppColors.Warning,
                                RoundedCornerShape(4.dp),
                            )
                    )
                    Spacer(Modifier.width(if (hudCompact) 6.dp else 8.dp))
                    Text(
                        text = buildString {
                            append(currentChannel?.group ?: "未加载")
                            append(" · ")
                            append(
                                when {
                                    state.error != null -> "播放出错"
                                    state.isBuffering -> "缓冲中"
                                    state.isPlaying -> "直播中"
                                    else -> "已暂停"
                                }
                            )
                        },
                        color = AppColors.TextSecondary,
                        fontSize = if (hudCompact) 12.sp else 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(if (hudCompact) 3.dp else 4.dp))
                Text(
                    text = currentChannel?.name ?: "正在加载直播源…",
                    color = Color.White,
                    fontSize = if (hudCompact) 19.sp else 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (flat.isNotEmpty()) {
                    Spacer(Modifier.height(if (hudCompact) 3.dp else 5.dp))
                    Text(
                        text = buildString {
                            val idx = flat.indexOfFirst { it.id == currentChannel?.id }
                            if (idx >= 0) append("第 ${idx + 1}/${flat.size} 个频道")
                        },
                        color = Color(0x99FFFFFF),
                        fontSize = if (hudCompact) 11.sp else 13.sp,
                        maxLines = 1,
                    )
                }
            }
        }

        // ---------------------------------------------------- 暂停
        // 暂停时给一个明显的中央图标，避免「画面不动」被当成卡住。
        // HUD 会自动收起，所以电视上也保留这个图标，否则暂停后屏幕上没有任何提示
        AnimatedVisibility(
            visible = currentChannel != null &&
                !state.isPlaying && !state.isBuffering && state.error == null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(148.dp)
                    .clip(CircleShape)
                    // 画面可能是全黑的夜景，纯半透明底会糊成一片，加一圈淡描边兜底
                    .background(Color(0xB3000000))
                    .border(1.dp, Color(0x33FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Pause,
                    contentDescription = "已暂停",
                    tint = Color.White,
                    modifier = Modifier.size(80.dp),
                )
            }
        }

        // ---------------------------------------------------- 缓冲
        if (state.isBuffering && state.error == null && currentChannel != null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = AppColors.Primary, strokeWidth = 3.dp)
                if (state.retryAttempt > 0) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "正在重连（第 ${state.retryAttempt} 次）",
                        color = AppColors.TextSecondary,
                        fontSize = 14.sp,
                    )
                }
            }
        }

        // ---------------------------------------------------- 空源引导
        // 有源但一个频道都没拉到（解析失败 / 节目单为空）时画面是全黑的，
        // 必须留一个看得见、点得到的入口，否则用户不知道该去哪添加直播源
        if (!sourceLoading && channels.isEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE60A0E14))
                    .padding(horizontal = if (touchMode) 24.dp else 42.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "没有可播放的频道",
                    color = Color.White,
                    fontSize = if (touchMode) 18.sp else 21.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (touchMode) "从右边缘向左滑，或点屏幕右侧 1/3" else "按遥控器「菜单」键",
                    color = AppColors.TextSecondary,
                    fontSize = if (touchMode) 13.sp else 15.sp,
                )
                Spacer(Modifier.height(14.dp))
                if (touchMode) {
                    Text(
                        text = "打开设置，添加直播源",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(AppColors.Primary)
                            .pointerInput(Unit) {
                                detectTapGestures { onOpenSources() }
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    )
                } else {
                    Text(
                        text = "打开设置，添加直播源",
                        color = AppColors.Primary,
                        fontSize = 15.sp,
                    )
                }
            }
        }

        // ---------------------------------------------------- 出错
        state.error?.let { message ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE60A0E14))
                    .padding(horizontal = 40.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(message, color = AppColors.TextPrimary, fontSize = 18.sp)
                Spacer(Modifier.height(12.dp))
                Text("按 OK 重试", color = AppColors.TextSecondary, fontSize = 14.sp)
            }
        }

        // ---------------------------------------------------- 退出确认提示
        AnimatedVisibility(
            visible = exitHintVisible && !pickerOpen,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(250)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xE60A0E14))
                    .padding(horizontal = 26.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "再按一次返回键退出应用",
                    color = Color.White,
                    fontSize = 17.sp,
                )
            }
        }

        // ---------------------------------------------------- 选台弹窗
        // 弹窗打开时压暗画面，点遮罩可关闭（触屏）
        if (pickerOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x7A000000))
                    .pointerInput(Unit) {
                        detectTapGestures { if (touchMode) pickerOpen = false }
                    }
            )
        }

        AnimatedVisibility(
            visible = pickerOpen,
            enter = fadeIn(tween(140)) + slideInHorizontally(tween(220)) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { it / 3 },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight(0.88f)
                    .fillMaxWidth(0.72f)
                    .padding(end = 28.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFA0A0E14))
                    .border(1.dp, AppColors.Divider, RoundedCornerShape(18.dp))
                    // 触屏：面板上向右滑关闭
                    .pointerInput(touchMode) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = { if (touchMode && total > 90f) pickerOpen = false },
                            onHorizontalDrag = { _, dragAmount -> total += dragAmount },
                        )
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Row(Modifier.weight(1f)) {
                    // 左：频道
                    Column(Modifier.weight(1f)) {
                        PickerHeader(
                            title = "频道",
                            subtitle = "${previewList.size} 个",
                            hint = when {
                                touchMode -> "点一下即播放"
                                focusCol == 0 -> "▲▼ 选择  OK 播放  ▶ 切到分类"
                                else -> ""
                            },
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyColumn(
                            state = chListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            itemsIndexed(previewList, key = { _, c -> c.id }) { index, ch ->
                                PickerRow(
                                    index = index + 1,
                                    label = ch.name,
                                    focused = focusCol == 0 && index == chIndex,
                                    active = ch.id == currentChannel?.id,
                                    onTap = if (!touchMode) null else {
                                        {
                                            if (ch.id != currentChannel?.id) onPlay(ch)
                                            pickerOpen = false
                                        }
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(14.dp))

                    // 右：分类
                    Column(Modifier.width(260.dp)) {
                        PickerHeader(
                            title = "分类",
                            subtitle = "${groups.size} 个",
                            hint = when {
                                touchMode -> "点一下切换分类"
                                focusCol == 1 -> "▲▼ 选择  OK 确认"
                                else -> ""
                            },
                            // 设置入口就摆在「点一下切换分类」的右边
                            trailing = {
                                Spacer(Modifier.width(10.dp))
                                SettingsChip(
                                    focused = focusCol == 2,
                                    onTap = {
                                        pickerOpen = false
                                        onOpenSources()
                                    },
                                )
                            },
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyColumn(
                            state = catListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            itemsIndexed(groups) { index, group ->
                                PickerRow(
                                    index = index + 1,
                                    label = group,
                                    focused = focusCol == 1 && index == safeCat,
                                    active = group == currentChannel?.group,
                                    highlightCount = channels.count { it.group == group },
                                    onTap = if (!touchMode) null else {
                                        {
                                            // 点分类：选中并把频道列切到该分类
                                            catIndex = index
                                            focusCol = 1
                                            chIndex = 0
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分类表头右侧的「⚙ 设置」入口（管理直播源） */
@Composable
private fun SettingsChip(focused: Boolean, onTap: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (focused) AppColors.Primary else AppColors.SurfaceHigh)
            .pointerInput(onTap) { detectTapGestures { onTap() } }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "⚙",
            color = if (focused) Color.White else AppColors.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = "设置",
            color = if (focused) Color.White else AppColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

// ------------------------------------------------------------------ 组件

@Composable
private fun PickerHeader(
    title: String,
    subtitle: String,
    hint: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = AppColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Text(subtitle, color = AppColors.TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        if (hint.isNotBlank()) {
            Text(
                text = hint,
                color = AppColors.Primary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun PickerRow(
    index: Int,
    label: String,
    focused: Boolean,
    active: Boolean,
    highlightCount: Int? = null,
    onTap: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    focused -> AppColors.Primary
                    active -> AppColors.SurfaceHigh
                    else -> Color.Transparent
                }
            )
            .then(
                if (onTap == null) Modifier
                else Modifier.pointerInput(onTap) { detectTapGestures { onTap() } }
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index > 0) {
            Text(
                text = index.toString().padStart(2, '0'),
                color = if (focused) Color(0xCCFFFFFF) else Color(0x668FA3BF),
                fontSize = 12.sp,
                modifier = Modifier.width(26.dp),
            )
        }
        Text(
            text = label,
            color = when {
                focused -> Color.White
                active -> AppColors.Primary
                else -> AppColors.TextPrimary
            },
            fontSize = 16.sp,
            fontWeight = if (focused || active) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (highlightCount != null) {
            Text(
                text = highlightCount.toString(),
                color = if (focused) Color(0xCCFFFFFF) else Color(0x668FA3BF),
                fontSize = 12.sp,
            )
        }
        if (active && !focused) {
            Spacer(Modifier.width(8.dp))
            Text("播放中", color = AppColors.Success, fontSize = 11.sp)
        }
    }
}
