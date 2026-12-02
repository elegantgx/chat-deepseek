package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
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

/** 非主窗口区域（抽屉 + 页面让出来的地方）的蒙版浓度；随进度线性变浅，全开为 0。 */
private const val DRAWER_SCOPE_ALPHA = 0.20f

/**
 * 11/37/12 的宿主：聊天页与抽屉**同一个组合**，抽屉进度跟手。
 *
 * 为什么不能只在 ChatDrawer 路由里画一个静态抽屉：稿子的 12 是「聊天页被推到右边、
 * 缩 5%，露出左侧 310dp」，手指横向拖动时页面应该连续跟手，松手才吸附到打开/关闭。
 * 只在两个路由之间切换做不到中间态，所以进度 [progress] 是这里的状态：
 *
 * - 0 = 关闭（页面铺满、抽屉被盖住）；1 = 打开（页面 translateX 到 321.75dp、scale .95）。
 * - 横向拖动按 `delta / (屏宽 × 0.6)` 连续改进度；松手按速度/阈值吸附，并只在这时发
 *   [UiEvent.OpenDrawer] / [UiEvent.CloseDrawer]，状态机仍是出口表的事实源。
 * - 松手吸附用 spring，并把拖动末速度作为初速度传进去：猛拉一下不会先「停住」再慢慢走，
 *   而是顺着手指的方向继续走完（之前 tween + 零初速度就是这个卡顿感的来源）。
 * - **所有跟手量都在 `graphicsLayer` 的绘制阶段读 [progress]**：动画每一帧只失效绘制，
 *   不重组 `ChatWithDrawer`（更不会带着整棵 ChatScreen 一起重组），滑动才跟得住。
 * - 视觉分层（照录屏）：抽屉滑入 → **非主窗口区域蒙一层黑纱** → 页面卡片（带圆角、投影）。
 *   蒙版和投影都随进度变浅：拖动中途抽屉是压暗的，全开时蒙版消失、抽屉恢复正常亮度，
 *   只剩页面卡片自己的一圈投影。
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
    // 拖动松手时交给吸附动画的初速度（进度单位/秒）。路由变化触发的吸附在
    // LaunchedEffect(open) 里消费它，这样「松手 + 换路由」只会有一次动画。
    var pendingVelocity by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun animateTo(target: Float, initialVelocity: Float = 0f) {
        animJob?.cancel()
        animJob = scope.launch {
            animate(
                initialValue = progress,
                targetValue = target,
                initialVelocity = initialVelocity,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            ) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
        }
    }

    LaunchedEffect(open) {
        if (dragging) return@LaunchedEffect
        val velocity = pendingVelocity
        pendingVelocity = 0f
        animateTo(if (open) 1f else 0f, velocity)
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
                        // 手指速度（px/s）换算成进度速度；spring 会带着它继续走。
                        val progressVelocity = velocity / travelPx
                        if (shouldOpen != open) {
                            // 路由要变：让 LaunchedEffect(open) 起动画，避免这里先起一次、
                            // 路由变化后再被零初速度的动画打断（那样猛拉的手感就丢了）。
                            pendingVelocity = progressVelocity
                            onEvent(if (shouldOpen) UiEvent.OpenDrawer else UiEvent.CloseDrawer)
                        } else {
                            animateTo(target, progressVelocity)
                        }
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
            // 非主窗口区域的蒙版：盖在抽屉上、页面卡片下。拖动中途抽屉压暗，随拉开变浅，
            // 全开时 alpha = 0（只剩页面卡片投影）。alpha 在绘制阶段读 progress，不触发重组。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = DRAWER_SCOPE_ALPHA * (1f - progress) }
                    .background(Color.Black),
            )
            // R 角固定 24：拉拽过程中不再从 0 长到 24。
            val pageShape = RoundedCornerShape(24.dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = progress
                        val scale = 1f - 0.05f * p
                        // 打开时可见左缘 = 321.75dp = 312（抽屉宽 310 + 12）+ 9.75（绕中心缩 5% 让出的部分）。
                        // 绕屏幕中心缩放会把左缘往右推 (1 - scale) × 层宽 / 2，位移里扣掉这一项。
                        // 页面就是一整屏：位置/缩放/圆角/投影全在绘制阶段设置，
                        // 不再为投影加宽或套 offset + padding 的层（那些会受父约束影响、把页面挤偏）。
                        val pageLeftPx = 321.75.dp.toPx() * p
                        translationX = pageLeftPx - (1f - scale) * size.width / 2f
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        // 圆角、投影只在页面被推起来后才有；投影随拉开变浅，但全开时仍留一圈
                        // 看得见的环影（10dp），拖动中途最深 20dp —— 抽屉整体要比输入卡重一档。
                        clip = p > 0.01f
                        shape = pageShape
                        shadowElevation = if (p > 0.01f) (10.dp + 10.dp * (1f - p)).toPx() else 0f
                        ambientShadowColor = Color.Black
                        spotShadowColor = Color.Black
                    }
                    .background(dsColors.bg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // 稿子的 .page-dim：页面内容压到 50%，卡片本身保持不透明（白色底不变）。
                        // 同样在绘制阶段读 progress，动画每帧不重组页面内容。
                        .graphicsLayer { alpha = 1f - 0.5f * progress },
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
