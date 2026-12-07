package com.iptv.live.ui.components

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.iptv.live.player.LivePlayerController

/**
 * 视频渲染面。
 *
 * 内嵌小窗与全屏播放页共用同一个 [LivePlayerController]，
 * 所以从首页切到全屏时画面是连续的，不会重新起播。
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    controller: LivePlayerController,
    modifier: Modifier = Modifier,
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                this.resizeMode = resizeMode
                player = controller.player
            }
        },
        update = { it.player = controller.player },
        modifier = modifier,
    )
}
