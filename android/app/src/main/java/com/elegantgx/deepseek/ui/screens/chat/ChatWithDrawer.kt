package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.ui.screens.DrawerScreen
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 11/37/12 的宿主：聊天页与抽屉**同一个组合**，抽屉进度跟手。
 *
 * 为什么不能只在 ChatDrawer 路由里画一个静态抽屉：稿子的 12 是「聊天页被推到右边、
 * 缩 5%、压暗，露出左侧 310dp」，手指横向拖动时页面应该连续跟手，松手才吸附到打开/关闭。
 * 只在两个路由之间切换做不到中间态，所以进度 [progress] 是这里的状态：
 *
 * - 0 = 关闭（页面铺满、抽屉被盖住）；1 = 打开（页面 translateX 312、scale .95、内容 50% 明暗）。
 * - 横向拖动按 `delta / (屏宽 × 0.7)` 连续改进度；松手按速度/阈值吸附，并只在这时发
 *   [UiEvent.OpenDrawer] / [UiEvent.CloseDrawer]，状态机仍是出口表的事实源。
 * - 打开后页面被一层透明层盖住：点页面等于关闭抽屉，不会误触聊天；抽屉本身不被盖。
 */
@Composable
fun ChatWithDrawer(
    runtime: ChatRuntime,
    ui: UiState,
    chat: ChatState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val open = ui.route is Route.ChatDrawer
    var progress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun animateTo(target: Float) {
        animJob?.cancel()
        animJob = scope.launch {
            animate(progress, target, animationSpec = tween(durationMillis = 220)) { value, _ ->
                progress = value
            }
        }
    }

    LaunchedEffect(open) {
        if (!dragging) animateTo(if (open) 1f else 0f)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(dsColors.bg),
    ) {
        val screenWidth = maxWidth
        // 手指走过的距离按屏宽的 0.6 折算成 0..1；约 58dp 就能过半，避免「拖半天不动」。
        val travelPx = with(LocalDensity.current) {
            (screenWidth * 0.6f).toPx().coerceAtLeast(1f)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        animJob?.cancel()
                        progress = (progress + delta / travelPx).coerceIn(0f, 1f)
                    },
                    onDragStarted = {
                        animJob?.cancel()
                        dragging = true
                    },
                    onDragStopped = { velocity ->
                        dragging = false
                        val shouldOpen = drawerShouldOpen(open, progress, velocity)
                        val target = if (shouldOpen) 1f else 0f
                        if (shouldOpen != open) {
                            onEvent(if (shouldOpen) UiEvent.OpenDrawer else UiEvent.CloseDrawer)
                        }
                        animateTo(target)
                    },
                ),
        ) {
            // 抽屉自己也跟手：从屏幕左侧 -310dp 滑到 0；不是固定抽屉被页面让出来。
            // 录屏里拖动中途抽屉内容被左缘裁掉，就是这个位移造成的。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = -DsDimens.drawerWidth.toPx() * (1f - progress)
                    },
            ) {
                DrawerScreen(
                    chat = chat,
                    info = info,
                    runtime = runtime,
                    onEvent = onEvent,
                    onOpenSession = onOpenSession,
                )
            }
            val scale = 1f - 0.05f * progress
            // R 角固定 24：拉拽过程中不再从 0 长到 24。
            val pageShape = RoundedCornerShape(24.dp)
            // 页面就是一整屏：不为了投影去加宽、也不套 offset + padding 的「层」。
            // 之前那套（层比屏幕宽 shadowPad、整体左移、内容再右 padding）会受父约束影响，
            // 一旦层的实际宽度和公式对不上，整屏（顶栏、空态、输入卡）就被挤偏，
            // 输入卡右边空一条、功能行放不下发送钮。页面的宽度和位置只由下面这一个 fillMaxSize 决定。
            //
            // 打开时可见左缘 = 321.75dp = 312（抽屉宽 310 + 12）+ 9.75（绕中心缩 5% 让出的部分）。
            // 绕屏幕中心缩放会把左缘往右推 (1 - scale) × 屏宽 / 2，所以位移里要扣掉这一项。
            val pageLeft = 321.75.dp * progress
            val translation = pageLeft - screenWidth * ((1f - scale) / 2f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = translation.toPx()
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .then(
                        // 投影只在页面被推起来后出现。elevation 阴影画在卡片轮廓外，
                        // 不需要给页面层加宽，所以页面布局不会因为它变形。
                        if (progress > 0.01f) {
                            Modifier.shadow(
                                elevation = 10.dp,
                                shape = pageShape,
                                clip = false,
                                ambientColor = Color.Black,
                                spotColor = Color.Black,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (progress > 0.01f) Modifier.clip(pageShape) else Modifier,
                    )
                    .background(dsColors.bg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // 稿子的 .page-dim：内容压到 50%，卡片本身保持不透明。
                        .alpha(1f - 0.5f * progress),
                ) {
                    ChatScreen(runtime = runtime, ui = ui, onEvent = onEvent)
                }
            }
        }
    }
}

/**
 * 松手时吸附到哪一态：速度优先，其次按方向用对称阈值。
 *
 * 从关闭态拖动：过 25% 就开；从打开态拖动：拉回 25% 就关。两个方向必须对称，
 * 否则会出现「开很容易、关要拖大半个屏」。
 */
internal fun drawerShouldOpen(open: Boolean, progress: Float, velocity: Float): Boolean = when {
    velocity > 600f -> true
    velocity < -600f -> false
    open -> progress >= 0.75f
    else -> progress > 0.25f
}
