package com.iptv.live.ui.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iptv.live.data.model.PlaylistSource
import com.iptv.live.data.net.LanSourceServer
import com.iptv.live.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 设置页右侧可执行的动作，顺序即列表顺序 */
private enum class SourceAction(val label: String, val icon: ImageVector) {
    USE("设为当前源", Icons.Filled.PlayArrow),
    REFRESH("刷新频道列表", Icons.Filled.Refresh),
    DELETE("删除这个源", Icons.Filled.Delete),
    ADD_URL("输入链接添加", Icons.Filled.Add),
    ADD_QR("手机扫码添加", Icons.Filled.QrCode2),
}

/**
 * 设置页（直播源管理），按电视遥控器习惯重排：
 *
 * - 左侧：直播源列表，▲▼ 选择，OK 立即切到该源
 * - 右侧：对选中源的操作（设为当前 / 刷新 / 删除）+ 添加源，◀▶ 在两栏间移动
 * - 底部：按键提示
 *
 * 按键全部在根节点用 onPreviewKeyEvent 处理，和播放页保持一致，不依赖 Compose 焦点系统；
 * 行本身带 clickable，所以手机上手指点也能用。
 */
@Composable
fun SourcesScreen(
    sources: List<PlaylistSource>,
    activeId: String?,
    loading: Boolean,
    onBack: () -> Unit,
    onAddUrl: (String) -> Unit,
    onSwitch: (PlaylistSource) -> Unit,
    onRemove: (PlaylistSource) -> Unit,
    /** 仅调试自测用（MIUI 禁止 adb 注入按键）：启动即展开某个弹层验证布局 */
    debugUrlDialog: Boolean = false,
    debugDeleteDialog: Boolean = false,
    debugQrDialog: Boolean = false,
) {
    val keyboard = LocalSoftwareKeyboardController.current

    // 0 = 左侧源列表，1 = 右侧操作列
    var focusCol by remember { mutableStateOf(0) }
    var listIndex by remember { mutableStateOf(0) }
    var actIndex by remember { mutableStateOf(0) }

    var urlDialogOpen by remember { mutableStateOf(debugUrlDialog) }
    var urlInput by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<PlaylistSource?>(null) }
    /** 删除确认框里：false = 取消（默认，防误删），true = 删除 */
    var confirmDelete by remember { mutableStateOf(false) }

    val rootFocus = remember { FocusRequester() }
    val urlFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val actState = rememberLazyListState()

    // ---- 扫码添加：本机起一个局域网服务，手机扫码打开网页把地址发回来
    var qrOpen by remember { mutableStateOf(debugQrDialog) }
    var qrAddress by remember { mutableStateOf<String?>(null) }
    var qrFailed by remember { mutableStateOf(false) }
    var qrReceived by remember { mutableStateOf("") }
    /** 扫码弹层里的按钮：0 = 添加，1 = 取消 */
    var qrButton by remember { mutableStateOf(1) }
    val lanServer = remember { LanSourceServer() }
    val scope = rememberCoroutineScope()

    val safeList = if (sources.isEmpty()) 0 else listIndex.coerceIn(0, sources.lastIndex)
    val selected = sources.getOrNull(safeList)

    val actions = buildList {
        if (selected != null) {
            add(SourceAction.USE)
            add(SourceAction.REFRESH)
            add(SourceAction.DELETE)
        }
        add(SourceAction.ADD_QR)
        add(SourceAction.ADD_URL)
    }
    val safeAct = actIndex.coerceIn(0, actions.lastIndex)

    fun moveList(delta: Int) {
        if (sources.isNotEmpty()) listIndex = (safeList + delta).coerceIn(0, sources.lastIndex)
    }

    fun moveAct(delta: Int) {
        actIndex = (safeAct + delta).coerceIn(0, actions.lastIndex)
    }

    fun submitUrl() {
        val value = urlInput.trim()
        if (value.isNotBlank()) {
            onAddUrl(value)
            urlInput = ""
            urlDialogOpen = false
        }
    }

    fun runAction(action: SourceAction) {
        when (action) {
            SourceAction.USE -> selected?.let { if (it.id != activeId) onSwitch(it) }
            SourceAction.REFRESH -> selected?.let { onSwitch(it) }
            SourceAction.DELETE -> selected?.let {
                confirmDelete = false
                pendingDelete = it
            }
            SourceAction.ADD_URL -> {
                urlInput = ""
                urlDialogOpen = true
            }
            SourceAction.ADD_QR -> {
                qrReceived = ""
                qrButton = 1
                qrOpen = true
            }
        }
    }

    fun submitQr() {
        val value = qrReceived.trim()
        if (value.isNotBlank()) {
            onAddUrl(value)
            qrOpen = false
        }
    }

    // 进页面即拿焦点，遥控器一按就有反应
    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }

    // 调试：源数据晚到，等第一个源出现再弹删除确认
    LaunchedEffect(debugDeleteDialog, sources.size) {
        if (debugDeleteDialog && pendingDelete == null) {
            sources.firstOrNull()?.let {
                pendingDelete = it
                confirmDelete = false
            }
        }
    }

    // 页面被销毁时不走「关闭弹层」那条路径，这里兜底释放端口
    DisposableEffect(Unit) { onDispose { lanServer.stop() } }

    // 扫码弹层：打开时起局域网服务（拿局域网 IP + 端口），关闭立刻停
    LaunchedEffect(qrOpen) {
        if (qrOpen) {
            qrReceived = ""
            qrFailed = false
            qrAddress = null
            qrAddress = withContext(Dispatchers.IO) { lanServer.start(scope) }
            qrFailed = qrAddress == null
            runCatching { rootFocus.requestFocus() }
        } else {
            lanServer.stop()
            qrAddress = null
            runCatching { rootFocus.requestFocus() }
        }
    }
    // 手机发来的地址：直接落到弹层里的输入框，焦点移到「添加」
    LaunchedEffect(qrOpen) {
        if (!qrOpen) return@LaunchedEffect
        lanServer.received.collect { url ->
            qrReceived = url
            qrButton = 0
        }
    }

    // 输入框弹出后自动聚焦（电视上按 OK 会调出系统输入法）
    LaunchedEffect(urlDialogOpen) {
        if (urlDialogOpen) {
            delay(150)
            runCatching { urlFocus.requestFocus() }
        } else {
            keyboard?.hide()
            runCatching { rootFocus.requestFocus() }
        }
    }

    // 选中项滚动到可视区
    LaunchedEffect(focusCol, safeList, sources.size) {
        if (focusCol == 0 && sources.isNotEmpty()) {
            listState.animateScrollToItem(safeList)
        }
    }
    // 右侧面板：结构会随「有无选中源」变化（首帧还没读到源时没有前三项），
    // LazyColumn 会以首个可见项的 key 为锚点，导致后补的项被顶到视口外。
    // 所以不在操作列时强制回到顶部，在操作列时对准焦点项。
    LaunchedEffect(focusCol, safeAct, actions.size, selected?.id) {
        if (focusCol == 1) {
            actState.animateScrollToItem(safeAct.coerceAtLeast(0))
        } else {
            actState.scrollToItem(0)
        }
    }

    // 没有任何源时，焦点直接落在右侧「添加」，不用先按右键
    LaunchedEffect(sources.isEmpty()) {
        focusCol = if (sources.isEmpty()) 1 else 0
    }

    BackHandler {
        when {
            qrOpen -> qrOpen = false
            urlDialogOpen -> urlDialogOpen = false
            pendingDelete != null -> pendingDelete = null
            else -> onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 输入框打开时交给系统焦点 / 输入法处理，只拦返回键（BackHandler 已处理）
                if (urlDialogOpen) return@onPreviewKeyEvent false

                // 扫码弹层：只有「添加 / 取消」两个按钮，吃掉所有方向键别让底层列表动
                if (qrOpen) {
                    return@onPreviewKeyEvent when (e.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            qrButton = 1 - qrButton
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            if (qrButton == 0) submitQr() else qrOpen = false
                            true
                        }
                        Key.Back, Key.Escape -> {
                            qrOpen = false
                            true
                        }
                        else -> true
                    }
                }

                pendingDelete?.let { target ->
                    return@onPreviewKeyEvent when (e.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            confirmDelete = !confirmDelete
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            if (confirmDelete) onRemove(target)
                            pendingDelete = null
                            true
                        }
                        Key.Back, Key.Escape -> {
                            pendingDelete = null
                            true
                        }
                        else -> true
                    }
                }

                when (e.key) {
                    Key.DirectionUp -> {
                        if (focusCol == 0) moveList(-1) else moveAct(-1)
                        true
                    }
                    Key.DirectionDown -> {
                        if (focusCol == 0) moveList(1) else moveAct(1)
                        true
                    }
                    Key.DirectionRight -> {
                        if (focusCol == 0) {
                            focusCol = 1
                            actIndex = 0
                        }
                        true
                    }
                    Key.DirectionLeft -> {
                        if (focusCol == 1) focusCol = 0
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        if (focusCol == 0) selected?.let { onSwitch(it) }
                        else runAction(actions[safeAct])
                        true
                    }
                    Key.Back, Key.Escape -> {
                        onBack()
                        true
                    }
                    else -> false
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 42.dp, vertical = 16.dp)
        ) {
            HeaderRow(
                activeName = sources.firstOrNull { it.id == activeId }?.name,
                loading = loading,
            )
            Spacer(Modifier.height(12.dp))

            Row(Modifier.weight(1f).fillMaxWidth()) {
                SourcePanel(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    sources = sources,
                    safeIndex = safeList,
                    activeId = activeId,
                    focusedCol = focusCol == 0,
                    listState = listState,
                    onTapRow = { index ->
                        listIndex = index
                        focusCol = 0
                        sources.getOrNull(index)?.let { onSwitch(it) }
                    },
                )
                Spacer(Modifier.width(22.dp))
                ActionPanel(
                    modifier = Modifier.width(330.dp).fillMaxHeight(),
                    selected = selected,
                    activeId = activeId,
                    actions = actions,
                    focusedIndex = if (focusCol == 1) safeAct else -1,
                    listState = actState,
                    onTapAction = { action ->
                        actIndex = actions.indexOf(action)
                        focusCol = 1
                        runAction(action)
                    },
                )
            }

            Spacer(Modifier.height(10.dp))
            HintBar(
                text = if (sources.isEmpty()) {
                    "▲▼ 选择操作    OK 确认添加    返回 退出应用"
                } else if (focusCol == 0) {
                    "▲▼ 选择直播源    ▶ 更多操作    OK 立即播放    返回 回到播放"
                } else {
                    "▲▼ 选择操作    ◀ 回到列表    OK 确认    返回 回到播放"
                },
                trailing = "${sources.size} 个直播源",
            )
        }

        // ------------------------------------------------------ 添加链接
        // 输入法会盖住屏幕下半部分，所以做成顶部一行式弹层，按钮和输入框同排，永远露在外面
        if (urlDialogOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC000000))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .padding(top = 18.dp)
                        .width(680.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFA0A0E14))
                        .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "添加 M3U 链接",
                            color = AppColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "遥控器按 OK 调出输入法，手机上直接用键盘输入更快",
                            color = AppColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(urlFocus),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    "http://example.com/iptv.m3u",
                                    color = AppColors.TextSecondary,
                                    fontSize = 14.sp,
                                )
                            },
                            textStyle = TextStyle(fontSize = 15.sp, color = AppColors.TextPrimary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { submitUrl() }),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AppColors.Primary,
                                unfocusedBorderColor = AppColors.Divider,
                                cursorColor = AppColors.Primary,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                        )
                        Spacer(Modifier.width(10.dp))
                        PrimaryButton(
                            text = if (loading) "解析中…" else "添加",
                            enabled = !loading && urlInput.isNotBlank(),
                            onClick = { submitUrl() },
                        )
                        Spacer(Modifier.width(8.dp))
                        PlainButton(
                            text = "取消",
                            enabled = true,
                            onClick = { urlDialogOpen = false },
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------ 扫码添加
        // 电视上起一个局域网 HTTP 服务，手机扫码打开网页，粘贴地址后发送回电视；
        // 地址落到下面这个框里，遥控器按「添加」才真正去拉取校验
        if (qrOpen) {
            val qrBitmap = remember(qrAddress) {
                qrAddress?.let { qrCodeBitmap(it, 720) }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC000000))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(540.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFA0A0E14))
                        .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "手机扫码添加",
                            color = AppColors.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "手机和电视连同一个 Wi-Fi，扫码后在网页里粘贴直播源地址",
                            color = AppColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(12.dp))

                    Row {
                        // 左：二维码
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (qrBitmap != null) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .padding(8.dp)
                                ) {
                                    Image(
                                        bitmap = qrBitmap,
                                        contentDescription = "扫码添加直播源",
                                        modifier = Modifier.size(148.dp),
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(164.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(AppColors.Surface)
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (qrFailed) {
                                        Text(
                                            "无法启动局域网服务\n请确认电视已连上 Wi-Fi",
                                            color = AppColors.Error,
                                            fontSize = 12.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            color = AppColors.Primary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = qrAddress ?: "正在准备…",
                                color = AppColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(Modifier.width(18.dp))

                        // 右：手机发来的地址 + 操作
                        Column(Modifier.weight(1f)) {
                            Text("手机发来的地址", color = AppColors.TextSecondary, fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0A0E14))
                                    .border(
                                        width = 1.dp,
                                        color = if (qrReceived.isNotBlank()) AppColors.Primary else AppColors.Divider,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = qrReceived.ifBlank { "等待手机发送…" },
                                    color = if (qrReceived.isNotBlank()) AppColors.TextPrimary else AppColors.TextSecondary,
                                    fontSize = 14.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (qrReceived.isBlank()) {
                                    "扫码 → 粘贴地址 → 点「发送到电视」"
                                } else {
                                    "确认地址无误后按「添加」，会立刻拉取频道并校验"
                                },
                                color = AppColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 2,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DialogChoice(
                                    modifier = Modifier.weight(1f),
                                    text = "添加",
                                    focused = qrButton == 0,
                                    danger = false,
                                    enabled = qrReceived.isNotBlank(),
                                    onClick = { submitQr() },
                                )
                                DialogChoice(
                                    modifier = Modifier.weight(1f),
                                    text = "取消",
                                    focused = qrButton == 1,
                                    danger = false,
                                    onClick = { qrOpen = false },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------ 删除确认
        pendingDelete?.let { target ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC000000)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(520.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFA0A0E14))
                        .border(1.dp, AppColors.Divider, RoundedCornerShape(18.dp))
                        .padding(26.dp),
                ) {
                    Text(
                        "删除直播源",
                        color = AppColors.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "「${target.name}」删除后需要重新导入，确定继续吗？",
                        color = AppColors.TextSecondary,
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DialogChoice(
                            modifier = Modifier.weight(1f),
                            text = "取消",
                            focused = !confirmDelete,
                            danger = false,
                            onClick = { pendingDelete = null },
                        )
                        DialogChoice(
                            modifier = Modifier.weight(1f),
                            text = "删除",
                            focused = confirmDelete,
                            danger = true,
                            onClick = {
                                onRemove(target)
                                pendingDelete = null
                            },
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 区块

@Composable
private fun HeaderRow(activeName: String?, loading: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "设置",
            color = AppColors.TextPrimary,
            fontSize = 28.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            "直播源管理",
            color = AppColors.TextSecondary,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.weight(1f))
        if (loading) {
            CircularProgressIndicator(
                color = AppColors.Primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("正在解析…", color = AppColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.width(18.dp))
        }
        if (activeName != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.Surface)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(AppColors.Success, RoundedCornerShape(4.dp))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "使用中：$activeName",
                    color = AppColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(260.dp),
                )
            }
        }
    }
}

@Composable
private fun SourcePanel(
    modifier: Modifier,
    sources: List<PlaylistSource>,
    safeIndex: Int,
    activeId: String?,
    focusedCol: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onTapRow: (Int) -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0E141F))
            .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        SectionHeader(
            title = "直播源",
            count = "${sources.size} 个",
            hint = if (focusedCol) "OK 立即播放" else "",
        )
        Spacer(Modifier.height(10.dp))

        if (sources.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("还没有直播源", color = AppColors.TextSecondary, fontSize = 16.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "用右侧「输入链接添加」或「手机扫码添加」导入 M3U",
                        color = AppColors.Divider,
                        fontSize = 12.sp,
                    )
                }
            }
            return@Column
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(sources, key = { _, s -> s.id }) { index, source ->
                SourceRow(
                    index = index + 1,
                    source = source,
                    focused = focusedCol && index == safeIndex,
                    active = source.id == activeId,
                    onTap = { onTapRow(index) },
                )
            }
        }
    }
}

@Composable
private fun ActionPanel(
    modifier: Modifier,
    selected: PlaylistSource?,
    activeId: String?,
    actions: List<SourceAction>,
    focusedIndex: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onTapAction: (SourceAction) -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0E141F))
            .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        SectionHeader(
            title = "操作",
            // 选中源的真实地址放在这里，删除 / 切换前能确认是对哪个源操作
            count = selected?.location?.removePrefix("http://")?.removePrefix("https://")
                ?: "先添加一个源",
            hint = if (focusedIndex >= 0) "OK 确认" else "",
        )
        Spacer(Modifier.height(10.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            itemsIndexed(actions, key = { _, a -> a.name }) { index, action ->
                val isActiveUse = action == SourceAction.USE && selected?.id == activeId
                ActionRow(
                    action = action,
                    focused = index == focusedIndex,
                    // 已经是当前源时，「设为当前源」变灰但保留焦点位置，避免焦点跳走
                    muted = isActiveUse,
                    label = if (isActiveUse) "正在使用中" else action.label,
                    onTap = { onTapAction(action) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: String, hint: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = AppColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        // 中间整段都给副标题，右侧提示先量好宽度顶到边，这样地址只有真的放不下才省略
        Box(Modifier.weight(1f)) {
            Text(
                count,
                color = AppColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hint.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(hint, color = AppColors.Primary, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun SourceRow(
    index: Int,
    source: PlaylistSource,
    focused: Boolean,
    active: Boolean,
    onTap: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> AppColors.Primary
                    active -> AppColors.SurfaceHigh
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onTap)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = index.toString().padStart(2, '0'),
            color = if (focused) Color(0xCCFFFFFF) else Color(0x668FA3BF),
            fontSize = 13.sp,
            modifier = Modifier.width(30.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = source.name,
                color = when {
                    focused -> Color.White
                    active -> AppColors.Primary
                    else -> AppColors.TextPrimary
                },
                fontSize = 19.sp,
                fontWeight = if (focused || active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    append(if (source.isRemote) "远程" else "本地")
                    if (source.channelCount > 0) append(" · ${source.channelCount} 频道")
                    if (source.lastRefresh > 0) {
                        append(" · ")
                        append(formatTime(source.lastRefresh))
                    }
                },
                color = if (focused) Color(0xB3FFFFFF) else AppColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            Spacer(Modifier.width(8.dp))
            Text(
                "使用中",
                color = if (focused) Color.White else AppColors.Success,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun ActionRow(
    action: SourceAction,
    focused: Boolean,
    muted: Boolean,
    label: String,
    onTap: () -> Unit,
) {
    val danger = action == SourceAction.DELETE
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 添加类操作和源操作之间留个空档，视觉上分两组
            .padding(top = if (action == SourceAction.ADD_URL) 7.dp else 0.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) AppColors.Primary else Color.Transparent)
            .clickable(onClick = onTap)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = action.icon,
            contentDescription = null,
            tint = when {
                focused -> Color.White
                muted -> Color(0x668FA3BF)
                danger -> AppColors.Error
                else -> AppColors.TextSecondary
            },
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(11.dp))
        Text(
            text = label,
            color = when {
                focused -> Color.White
                muted -> Color(0x668FA3BF)
                danger -> AppColors.Error
                else -> AppColors.TextPrimary
            },
            fontSize = 16.sp,
            fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HintBar(text: String, trailing: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x66000000))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Color(0x99FFFFFF), fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Text(trailing, color = Color(0x668FA3BF), fontSize = 13.sp)
    }
}

// ------------------------------------------------------------------ 按钮

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (enabled) AppColors.Primary else AppColors.SurfaceHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else AppColors.TextSecondary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun PlainButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(AppColors.SurfaceHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(text, color = AppColors.TextPrimary, fontSize = 13.sp)
    }
}

@Composable
private fun DialogChoice(
    modifier: Modifier,
    text: String,
    focused: Boolean,
    danger: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused && enabled -> if (danger) AppColors.Error else AppColors.Primary
                    else -> AppColors.SurfaceHigh
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                focused && enabled -> Color.White
                !enabled -> Color(0x668FA3BF)
                danger -> AppColors.Error
                else -> AppColors.TextPrimary
            },
            fontSize = 15.sp,
            fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
