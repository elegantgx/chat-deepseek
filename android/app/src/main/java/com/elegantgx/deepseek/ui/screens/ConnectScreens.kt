package com.elegantgx.deepseek.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.admin.AdminResult
import com.elegantgx.deepseek.data.admin.AccountRole
import com.elegantgx.deepseek.data.admin.LocalAccount
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.InitPacing
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.Server
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.connection.displayOrigin
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.ui.components.DsBadge
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsDangerButton
import com.elegantgx.deepseek.ui.components.DsField
import com.elegantgx.deepseek.ui.components.DsFormCard
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsGhostButton
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPill
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPillTone
import com.elegantgx.deepseek.ui.components.DsPrepRow
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSecondaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsSpinner
import com.elegantgx.deepseek.ui.components.DsStep
import com.elegantgx.deepseek.ui.components.DsStepState
import com.elegantgx.deepseek.ui.components.DsStepsProgressCard
import com.elegantgx.deepseek.ui.components.DsStepsCard
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.delay

/**
 * 连接链（01–06、08–10、14/15、16/17、18/19、44/45、46、47）的换装表现层。
 *
 * 事实源是 `docs/android/mockups/screens/{launch,server-*,account-create*}.html` 与 `mockup.css`：
 * 这一轮按稿逐屏核对了结构、间距、按钮形状、错误位置与文案（2026-12-05），不再用
 * 「语义相近的旧文案/旧间距」凑。几处稿件里写死的规矩：
 *
 * - 02 有两套画法（`UiState.firstUse`）：首次只有两个**描边胶囊**动作；日常给当前那台
 *   加「当前」徽章 + 状态，动作用 46 高的**灰底禁用胶囊**「当前使用中」。主按钮在这里是错的。
 * - 整宽动作都是 `.btn-block`（胶囊形），状态卡里的并排按钮才是 12 圆角。
 * - 失败原因（`.loop-note.is-danger`）画在出问题的那张卡下面，不放到页面顶部。
 * - 03/04/05/08 的 `.steps-card` 是三步竖条：数据目录（DI 建好）→ 数据库（ipc 打开）→
 *   本机账户（06 那张表）；09/10 的「本机维护」是三行 64 高的双行设置行。
 *
 * 交互不动：事件名、按钮数量、读到的字段与函数签名保持 3a-1 的样子（`AppRoot` 直接调用）。
 */
// ---------- 01 首次启动 ----------

@Composable
fun LaunchScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 冷启动期间还不知道该去哪一屏（Bootstrapping）：只画品牌鲸鱼，不给一个「可能点错」的入口。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // 稿子 `.launch-whale`：132dp、brand 色；`.launch-center` 与按钮同组垂直居中、间距 44。
        DsIcon(
            icon = R.drawable.ds_whale,
            contentDescription = null,
            size = 132.dp,
            tint = dsColors.brand,
        )
        if (ui.busy == Busy.Bootstrapping) {
            DsText(
                text = tr(R.string.android_launch_loading),
                modifier = Modifier.padding(top = 44.dp),
                style = DsType.caption,
                color = dsColors.text3,
            )
        } else {
            Spacer(Modifier.height(44.dp))
            DsPrimaryButton(
                text = tr(R.string.android_choose_server),
                onClick = { onEvent(UiEvent.OpenPicker) },
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}

// ---------- 02 切换或添加服务器 ----------

@Composable
fun PickerScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 「现在站在哪台」以路由为准：02 自己的 current 是切走前的服务器，不另读一份可能过期的 info。
    val current = (ui.route as? Route.Picker)?.current
    val localCurrent = current is Server.Local
    val remoteCurrent = current as? Server.Remote
    val showCurrent = !ui.firstUse && current != null
    ScreenScaffold(tr(R.string.android_server), ui, onEvent) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ServerOptionCard(
                title = tr(R.string.android_local),
                icon = R.drawable.ds_phone,
                desc = tr(R.string.android_local_option_desc),
                mono = tr(R.string.android_local_loopback),
                badge = if (showCurrent && localCurrent) tr(R.string.android_current_badge) else null,
                status = if (showCurrent && localCurrent) {
                    if (ui.localRunning) {
                        tr(R.string.android_local_service_running_title) to dsColors.green
                    } else {
                        tr(R.string.android_local_service_stopped) to dsColors.dotMute
                    }
                } else {
                    null
                },
                current = showCurrent && localCurrent,
            ) {
                if (showCurrent && localCurrent) {
                    // 稿子 `.btn.is-disabled`：fill 底 + ink-3 字、46 高胶囊，不是主按钮。
                    DsSecondaryButton(
                        text = tr(R.string.android_using_now),
                        onClick = {},
                        enabled = false,
                        height = DsDimens.serverOptionAction,
                        shape = DsShapes.pill,
                    )
                } else {
                    DsGhostButton(
                        text = tr(R.string.android_connect_local),
                        onClick = { onEvent(UiEvent.PickLocal) },
                        enabled = ui.busy == Busy.None,
                        height = DsDimens.serverOptionAction,
                        shape = DsShapes.pill,
                    )
                }
            }
            ServerOptionCard(
                title = tr(R.string.android_remote),
                icon = R.drawable.ds_globe_line,
                desc = tr(R.string.android_remote_option_desc),
                mono = remoteCurrent?.origin,
                badge = if (showCurrent && remoteCurrent != null) tr(R.string.android_current_badge) else null,
                status = if (showCurrent && remoteCurrent != null) {
                    tr(R.string.android_connected) to dsColors.green
                } else {
                    null
                },
                current = showCurrent && remoteCurrent != null,
            ) {
                if (showCurrent && remoteCurrent != null) {
                    DsSecondaryButton(
                        text = tr(R.string.android_using_now),
                        onClick = {},
                        enabled = false,
                        height = DsDimens.serverOptionAction,
                        shape = DsShapes.pill,
                    )
                } else {
                    DsGhostButton(
                        text = tr(R.string.android_connect_remote),
                        onClick = { onEvent(UiEvent.PickRemote) },
                        enabled = ui.busy == Busy.None,
                        height = DsDimens.serverOptionAction,
                        shape = DsShapes.pill,
                    )
                }
            }
            // `.picker-notes`：与上一张卡 24、左缩进 20（内容列已缩进 18）。
            DsText(
                text = tr(R.string.android_picker_note),
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
                style = DsType.small,
                color = dsColors.text3,
            )
        }
    }
}

// ---------- 03 本机未初始化 ----------

@Composable
fun ServerUninitScreen(ui: UiState, admin: LocalAdmin, onEvent: (UiEvent) -> Unit) {
    val facts = rememberLocalFacts(admin, reloadKey = ui.busy)
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_local_not_initialized),
            dot = dsColors.dotMute,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_initialize),
                onClick = { onEvent(UiEvent.InitLocal) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        DsNote(tr(R.string.android_local_init_body))
        SwitchServerRow(onEvent)
    }
}

// ---------- 04 本机准备中 ----------

@Composable
fun ServerPreparingScreen(ui: UiState, admin: LocalAdmin, onEvent: (UiEvent) -> Unit) {
    val facts = rememberLocalFacts(admin, reloadKey = ui.busy)
    // 04 只负责前两步（第三步就是 06 那张表）：进度从 0 匀速推到 2，绿色竖线一路平滑长过去；
    // 到整数时当前步的转圈交叉淡成对钩、下一步开始转圈，最后第三步进入「进行中」并交棒给 06。
    // 真实初始化可能比动画快：执行器会按 InitPacing.MIN_DISPLAY_MS 兜住停留时长。
    val initProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        initProgress.animateTo(
            targetValue = 2f,
            animationSpec = tween(
                durationMillis = (InitPacing.STEP_MS * 2).toInt(),
                easing = LinearEasing,
            ),
        )
    }

    ScreenScaffold(
        tr(R.string.android_local),
        ui,
        onEvent,
        showError = false,
    ) {
        SystemStatusCard(
            status = tr(R.string.android_status_preparing),
            dot = dsColors.brand,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        ) {
            // 稿子 `.btn.is-disabled` 是灰底灰字（不是主按钮的半透明蓝），用禁用的次要按钮表达。
            DsSecondaryButton(
                text = tr(R.string.android_initializing),
                onClick = {},
                modifier = Modifier.weight(1f),
                enabled = false,
            )
        }
        Box(Modifier.padding(top = 12.dp)) {
            // 进度的读取收在这个小 composable 里：动画每帧只重绘这张步骤卡，
            // 不让整屏（状态卡、事实行）跟着 60fps 重组。
            InitStepsCard(initProgress)
        }
        DsNote(tr(R.string.android_local_init_progress))
    }
}

/** 04/08 共用的步骤卡：进度每帧从 [Animatable] 读一次，重组范围只限这张卡。 */
@Composable
private fun InitStepsCard(progress: Animatable<Float, *>) {
    DsStepsProgressCard(
        labels = listOf(
            tr(R.string.android_step_create_dir),
            tr(R.string.android_step_init_db),
            tr(R.string.android_step_create_account),
        ),
        progress = progress.value,
    )
}

// ---------- 05 本机初始化失败 ----------

@Composable
fun ServerFailedScreen(ui: UiState, admin: LocalAdmin, onEvent: (UiEvent) -> Unit) {
    val facts = rememberLocalFacts(admin, reloadKey = ui.busy)
    // 05 只有「初始化失败」这一个事实，ipc 不报失败发生在哪一步；按稿把失败落在第一步
    //（数据目录），并在 `docs/android-visual.md` 的已知偏差里记这一点。
    val steps = listOf(
        DsStep(tr(R.string.android_step_create_dir), DsStepState.Failed),
        DsStep(tr(R.string.android_step_init_db), DsStepState.Pending),
        DsStep(tr(R.string.android_step_create_account), DsStepState.Pending),
    )
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_local_start_failed),
            dot = dsColors.danger,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        ) {
            DsPrimaryButton(
                text = tr(R.string.retry),
                onClick = { onEvent(UiEvent.RetryInit) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        // 稿子 `.loop-note.is-danger`：失败原因紧贴状态卡下面。
        ui.error?.let { DsNote(it.text(), tone = DsMessageTone.Error) }
        Box(Modifier.padding(top = 12.dp)) { DsStepsCard(steps) }
        SwitchServerRow(onEvent)
    }
}

// ---------- 06 创建本机账户（07 是它的字段错误渲染） ----------

@Composable
fun AccountCreateScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    // 稿子是三个胶囊输入（用户名 / 密码 / 确认密码）；确认只做本地一致性检查，
    // 提交的仍然是 UiEvent.SubmitAccount(user, pass)，不新增事件。
    val mismatch = confirm.isNotEmpty() && confirm != pass
    val filled = user.isNotBlank() && pass.isNotEmpty() && confirm == pass
    ScreenScaffold(tr(R.string.android_create_local_account), ui, onEvent, showError = false) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DsPillField(
                value = user,
                onValueChange = { user = it },
                placeholder = tr(R.string.login_username),
                enabled = ui.busy == Busy.None,
                // 07 的字段错误渲染：用户名框红描边（服务端只回「创建失败」，指不出是哪一个）。
                error = ui.error != null,
            )
            // 稿子 07：`.form-error` 紧贴出错的用户名框（12/18 红字、左缩进 4）。
            ui.error?.let {
                DsFormMessage(
                    text = it.text(),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            DsPillField(
                value = pass,
                onValueChange = { pass = it },
                placeholder = tr(R.string.login_password),
                enabled = ui.busy == Busy.None,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            DsPillField(
                value = confirm,
                onValueChange = { confirm = it },
                placeholder = tr(R.string.android_confirm_password),
                enabled = ui.busy == Busy.None,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            if (mismatch) {
                DsFormMessage(
                    text = tr(R.string.android_password_mismatch),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            // 稿子 `.pill-hint`：没有错误时才出现（07 的错误态里这行让位给红字）。
            if (ui.error == null && !mismatch) {
                DsText(
                    text = tr(R.string.android_account_create_hint),
                    modifier = Modifier.padding(start = 4.dp),
                    style = DsType.fieldHint,
                    color = dsColors.text3,
                )
            }
        }
        // 稿子 `.pill-submit`：与提示 20（内容列 12 + 8）。
        Box(Modifier.padding(top = 8.dp)) {
            DsPrimaryButton(
                text = tr(R.string.android_create),
                onClick = { onEvent(UiEvent.SubmitAccount(user, pass)) },
                enabled = filled && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}

// ---------- 08 初始化完成（停几秒，自动进 09） ----------

@Composable
fun ServerReadyScreen(ui: UiState, admin: LocalAdmin, onEvent: (UiEvent) -> Unit) {
    val facts = rememberLocalFacts(admin, reloadKey = ui.busy)
    // 08 落屏时账户刚创建完：第三步从「进行中」补成对钩，绿色竖线一路长过去。
    // 停留时长由执行器按 InitPacing.READY_DISPLAY_MS 兜住——对钩画上去就被看见，
    // 不是落屏即跳走（以前 08 是画完立刻 swap 09，第三颗对钩等于没出现）。
    val doneProgress = remember { Animatable(2f) }
    LaunchedEffect(Unit) {
        // 先让第三步的转圈露一下脸，再交叉淡成对钩：账户是真的刚创建完，
        // 直接「啪」一下满屏对钩看起来像页面本来就是静态的。
        delay(300)
        doneProgress.animateTo(
            targetValue = 3f,
            animationSpec = tween(durationMillis = 600),
        )
    }
    // 08 会自动离开，所以按 3a-1 的约定不给返回入口（壳的 back=false）。
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, back = false, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_setup_complete),
            dot = dsColors.green,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        )
        Box(Modifier.padding(top = 12.dp)) { InitStepsCard(doneProgress) }
        DsNote(tr(R.string.android_ready_note))
    }
}

// ---------- 09 本机已停止 ----------

@Composable
fun ServerStoppedScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    val facts = rememberLocalFacts(admin, overview = true, reloadKey = ui.busy)
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_local_service_stopped),
            dot = statusIndicator(ui, dsColors.dotMute),
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_start_service),
                onClick = { onEvent(UiEvent.StartService) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        ui.error?.let { DsNote(it.text(), tone = DsMessageTone.Error) }
        DsNote(tr(R.string.android_local_service_stopped_body))
        MaintenanceRows(facts, onEvent)
        SwitchServerRow(onEvent)
    }
}

// ---------- 10 本机运行中 ----------

@Composable
fun ServerLocalScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    val facts = rememberLocalFacts(admin, overview = true, reloadKey = ui.busy)
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_local_service_running_title),
            dot = statusIndicator(ui, dsColors.green),
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(facts),
        ) {
            // 稿子是并排两个 44dp 按钮：重启（fill 底）+ 停止服务（danger 描边）。
            DsSecondaryButton(
                text = tr(R.string.android_restart),
                onClick = { onEvent(UiEvent.RestartService) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
            DsDangerButton(
                text = tr(R.string.android_stop_service),
                onClick = { onEvent(UiEvent.StopService) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        ui.error?.let { DsNote(it.text(), tone = DsMessageTone.Error) }
        // 稿子 10 的「本机维护」组与状态卡留 28（内容列 12 + 16）。
        MaintenanceRows(facts, onEvent, topExtra = 16.dp)
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_local_detail))
    }
}

// ---------- 14 远程探活（15 是它的错误渲染） ----------

@Composable
fun HealthzScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var origin by rememberSaveable { mutableStateOf(ui.server.displayOrigin().orEmpty()) }
    // 探活中的转圈画在地址框内部右侧、轮廓用品牌色表示「正在处理」，
    // 不再另起一行忙碌提示（那一行会把「正在连接」和输入框拆成两处）。
    val probing = ui.busy == Busy.Probing
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent, showError = false) {
        DsFormCard {
            DsField(
                value = origin,
                onValueChange = { origin = it },
                label = tr(R.string.android_server_address),
                placeholder = "https://chat.example.com",
                // 15 的错误渲染：普通提示保留，红色原因再占一行，输入框同时描危险色。
                hint = tr(R.string.android_address_hint),
                error = ui.error?.text(),
                enabled = ui.busy == Busy.None,
                keyboardType = KeyboardType.Uri,
                highlight = probing,
                trailing = if (probing) {
                    {
                        DsSpinner(
                            modifier = Modifier.padding(end = 2.dp),
                            size = 16.dp,
                            color = dsColors.brand,
                        )
                    }
                } else {
                    null
                },
            )
        }
        // `.form-submit`：与表单卡 16（内容列 12 + 4）。
        Box(Modifier.padding(top = 4.dp)) {
            WideButton(tr(R.string.android_test_connection), ui, enabled = origin.isNotBlank()) {
                onEvent(UiEvent.SubmitOrigin(origin))
            }
        }
        // `.form-content .settings-group`：与提交按钮 28（内容列 12 + 16）。
        Box(Modifier.padding(top = 16.dp)) {
            DsSettingsGroup(title = tr(R.string.android_prep_title)) {
                DsPrepRow(tr(R.string.android_prep_server))
                DsPrepRow(tr(R.string.android_prep_credentials))
            }
        }
    }
}

// ---------- 44 探活成功 ----------

@Composable
fun HealthzOkScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent, showError = false) {
        DsFormCard {
            // 只读地址：稿子 `.field` 是展示用的等宽行，DsField 的 readOnly 就是它。
            DsField(
                value = ui.server.displayOrigin().orEmpty(),
                onValueChange = {},
                label = tr(R.string.android_server_address),
                readOnly = true,
            )
            // `.loop-note.is-ok`：卡内、与字段 24、左缩进 17（卡自身 16 内边距）。
            DsNote(
                text = tr(R.string.android_healthz_ok_body),
                tone = DsMessageTone.Success,
                topPadding = 24.dp,
            )
        }
        Box(Modifier.padding(top = 4.dp)) {
            WideButton(tr(R.string.login_action), ui) { onEvent(UiEvent.SubmitLogin("", "")) }
        }
    }
}

// ---------- 16 / 46 登录（17 是它们的错误渲染） ----------

@Composable
fun RemoteLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    LoginBody(
        ui = ui,
        onEvent = onEvent,
        server = ui.server.displayOrigin() ?: tr(R.string.android_remote_server),
        serverIcon = R.drawable.ds_globe_line,
        note = R.string.android_login_note_remote,
    )
}

@Composable
fun LocalLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 46 与 16 的唯一区别：这里写「内置后端」，不出现地址。
    LoginBody(
        ui = ui,
        onEvent = onEvent,
        server = tr(R.string.android_builtin_backend),
        serverIcon = R.drawable.ds_server,
        note = R.string.android_login_note_local,
    )
}

@Composable
private fun LoginBody(
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
    server: String,
    serverIcon: Int,
    note: Int,
) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    AuthPage(onEvent) {
        // 稿子 `.auth-title`：25/32 SemiBold 居中。
        DsText(
            text = tr(R.string.login_action),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 44.dp),
            style = DsType.authTitle,
            color = dsColors.text,
            textAlign = TextAlign.Center,
        )
        // `.login-server`：56 高胶囊、fill2 底；地址 15 等宽 + 右侧「绿点 + 已连接」。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 36.dp)
                .height(DsDimens.pillField)
                .clip(DsShapes.pill)
                .background(dsColors.fill2)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 稿子 `.login-server-icon`：20dp 的品牌栏图标（远程地球 / 本机服务器）。
            DsIcon(icon = serverIcon, contentDescription = null, size = 20.dp, tint = dsColors.text)
            DsText(
                text = server,
                modifier = Modifier.weight(1f),
                style = DsType.loginServerName,
                color = dsColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            StatusDot(color = dsColors.green, size = 6.dp)
            DsText(
                text = tr(R.string.android_connected),
                style = DsType.loginStatus,
                color = dsColors.text3,
            )
        }
        Column(
            modifier = Modifier.padding(top = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            DsPillField(
                value = user,
                onValueChange = { user = it },
                placeholder = tr(R.string.login_username),
                enabled = ui.busy == Busy.None,
                // 17：服务端只回「凭据不对」，指不出是哪一个，两个框一起标红。
                error = ui.error != null,
            )
            DsPillField(
                value = pass,
                onValueChange = { pass = it },
                placeholder = tr(R.string.login_password),
                enabled = ui.busy == Busy.None,
                error = ui.error != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
        }
        // 17 是这一屏的错误渲染：红字在字段下面，字段留着让用户改。
        if (ui.error != null) {
            DsFormMessage(
                text = ui.error?.text(),
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
            )
        }
        // `.login-submit`：与字段 40；有错误行时 28（`.form-error + .login-submit`）。
        Box(Modifier.padding(top = if (ui.error != null) 28.dp else 40.dp)) {
            DsPrimaryButton(
                text = tr(R.string.android_sign_in_and_chat),
                onClick = { onEvent(UiEvent.SubmitLogin(user, pass)) },
                enabled = filled && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
        // `.login-note`：12/18 居中、与按钮 20。
        DsText(
            text = tr(note),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp),
            style = DsType.small,
            color = dsColors.text3,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 稿子 `.login-page.is-white` / `.auth-appbar` / `.login-body` 的页面壳：
 * 白底、只放返回钮的 56dp 顶栏、18dp 左右留白。**与 [ScreenScaffold] 的区别是**
 * 登录页没有居中标题与 groupBg 页底（大标题在正文里），所以不复用那个壳。
 */
@Composable
private fun AuthPage(
    onEvent: (UiEvent) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(dsColors.bg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DsDimens.settingsAppbar)
                    .padding(horizontal = DsDimens.settingsPadH),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(34.dp)
                        .clip(DsShapes.pill)
                        .background(dsColors.chipFill)
                        .then(Modifier.clickableNoIndication { onEvent(UiEvent.Back) }),
                    contentAlignment = Alignment.Center,
                ) {
                    DsIcon(
                        icon = R.drawable.ds_back,
                        contentDescription = stringResource(R.string.android_back),
                        size = 18.dp,
                        tint = dsColors.text,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DsDimens.settingsPadH)
                    .padding(bottom = 24.dp),
                content = content,
            )
        }
    }
}

// ---------- 18 远程已连接 ----------

@Composable
fun RemoteDetailScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_connected),
            dot = dsColors.green,
            pill = tr(R.string.android_remote),
            rows = remoteServerRows(info.target?.baseUrl, info),
        ) {
            DsDangerButton(
                text = tr(R.string.android_disconnect),
                onClick = { onEvent(UiEvent.Disconnect) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_remote_detail))
    }
}

// ---------- 19 远程已断开 ----------

@Composable
fun RemoteOfflineScreen(
    ui: UiState,
    /** 断开前最后一份已连接身份：`_info` 在断开时清空，用它在 19 上补「账户」行。 */
    lastKnown: ConnectionInfo?,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_remote_offline),
            dot = statusIndicator(ui, dsColors.danger),
            pill = tr(R.string.android_remote),
            // 地址从路由取；账户行用断开前的最后一份身份（同一台服务器才用）。
            rows = remoteServerRows(ui.server.displayOrigin(), lastKnown.forOrigin(ui.server.displayOrigin())),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_connect),
                onClick = { onEvent(UiEvent.Connect) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        ui.error?.let { DsNote(it.text(), tone = DsMessageTone.Error) }
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_remote_detail))
    }
}

// ---------- 45 远程重连失败 ----------

@Composable
fun RemoteFailedScreen(
    ui: UiState,
    /** 同上：45 的「账户」行用最后一次连上时的用户名（只认同 origin）。 */
    lastKnown: ConnectionInfo?,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent, showError = false) {
        SystemStatusCard(
            status = tr(R.string.android_remote_offline),
            dot = statusIndicator(ui, dsColors.danger),
            pill = tr(R.string.android_remote),
            rows = remoteServerRows(ui.server.displayOrigin(), lastKnown.forOrigin(ui.server.displayOrigin())),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_reconnect),
                onClick = { onEvent(UiEvent.Reconnect) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        // 稿子 45：失败原因在状态卡下面、切换服务器卡上面。
        ui.error?.let { DsNote(it.text(), tone = DsMessageTone.Error) }
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_remote_detail))
    }
}

// ---------- 47 退出登录确认 ----------

@Composable
fun LogoutDialog(ui: UiState, onEvent: (UiEvent) -> Unit) {
    DsConfirmDialog(
        title = tr(R.string.android_logout_title),
        body = tr(R.string.android_logout_body),
        confirmText = tr(R.string.logout),
        onConfirm = { onEvent(UiEvent.ConfirmLogout) },
        onDismiss = { onEvent(UiEvent.CancelDialog) },
        danger = true,
    )
}

// =================================================================================================
// 稿件里的共同块（只在连接组用，所以留在本文件；跨组复用时再提到 ui/components）
// =================================================================================================

/** 稿子 `.kv` 的一行；[mono] 为 false 时用 UI 字体（账户名那种纯文字值）。 */
private data class KvLine(val label: String, val value: String, val mono: Boolean = true)

/**
 * 本机状态卡要读的三件事：监听地址、数据目录、版本。都来自 ipc 的 `config.get`
 * （数据目录/版本）与 `system.status`（真实监听地址），关闭服务时监听地址会回落到「服务未运行」。
 * 页面退出/切屏就重新拉一次，不做缓存。
 */
private data class LocalFacts(
    val listen: String = "",
    val dataDir: String = "",
    val version: String = "",
    val accounts: List<LocalAccount>? = null,
    val backupCount: Int? = null,
)

@Composable
private fun rememberLocalFacts(
    admin: LocalAdmin,
    overview: Boolean = false,
    /** 跨屏保留的状态（忙碌态）：动作结束后重新读一次，重启服务换了端口也不会停在旧值上。 */
    reloadKey: Any? = null,
): LocalFacts {
    var facts by remember { mutableStateOf(LocalFacts()) }
    LaunchedEffect(overview, reloadKey) {
        var next = LocalFacts()
        when (val host = admin.host()) {
            is AdminResult.Ok -> next = next.copy(
                listen = host.value.listen,
                dataDir = host.value.dataDir,
                version = host.value.version,
            )
            is AdminResult.Failed -> Unit
        }
        if (overview) {
            when (val accounts = admin.accounts()) {
                is AdminResult.Ok -> next = next.copy(accounts = accounts.value)
                is AdminResult.Failed -> Unit
            }
            when (val backups = admin.backups()) {
                is AdminResult.Ok -> next = next.copy(backupCount = backups.value.backups.size)
                is AdminResult.Failed -> Unit
            }
        }
        facts = next
    }
    return facts
}

/** 本机状态卡的三个事实行：监听 / 版本 / 数据目录（数据目录按稿显示 `files/data` 这类相对路径）。 */
@Composable
private fun localServerRows(facts: LocalFacts): List<KvLine> {
    val listen = facts.listen.takeIf { it.isNotBlank() && !it.endsWith(":0") }
    val rows = mutableListOf(
        KvLine(tr(R.string.android_status_listen), listen ?: tr(R.string.android_service_not_running)),
        KvLine(
            tr(R.string.android_version),
            facts.version.ifBlank { BuildConfig.VERSION_NAME },
        ),
    )
    if (facts.dataDir.isNotBlank()) {
        rows += KvLine(tr(R.string.android_fact_data_dir), dataDirLabel(facts.dataDir))
    }
    return rows
}

/** 绝对路径按稿缩成相对 App 私有目录的写法：`…/files/data` → `files/data`。 */
private fun dataDirLabel(raw: String): String {
    val marker = raw.indexOf("/files/")
    return if (marker >= 0) raw.substring(marker + 1) else raw
}

/**
 * 断开/失败时 `_info` 已经被清空；只有「同一个 origin 的最后一份身份」才拿来补账户行，
 * 避免换到别的服务器后还挂着上一台的用户名。
 */
private fun ConnectionInfo?.forOrigin(origin: String?): ConnectionInfo? =
    this?.takeIf { origin != null && it.target?.baseUrl == origin }

/** 远程状态卡：地址 + 账户（没有身份时只剩地址）。版本号服务端没暴露给 App，不画。 */
@Composable
private fun remoteServerRows(address: String?, info: ConnectionInfo?): List<KvLine> {
    val rows = mutableListOf(KvLine(tr(R.string.android_fact_address), address ?: "-"))
    val account = info?.username?.takeIf { it.isNotBlank() }
    if (account != null) {
        rows += KvLine(tr(R.string.android_fact_account), account, mono = false)
    }
    return rows
}

/**
 * 稿子 `.status-card`：白卡 16 圆角、内边距 16/17；首行 = 10dp 状态点 + 24/30 状态字 + 右侧
 * 状态胶囊；下面是 `.kv-list`（label 13/18 text3、值 12.5 等宽右对齐、行距 10），
 * 底部可选一行按钮（间距 10）。
 */
@Composable
private fun SystemStatusCard(
    status: String,
    dot: Color,
    pill: String? = null,
    rows: List<KvLine> = emptyList(),
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DsShapes.card)
            .background(dsColors.card)
            .padding(horizontal = 17.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            StatusDot(color = dot)
            DsText(
                text = status,
                modifier = Modifier.weight(1f),
                style = DsType.status,
                color = dsColors.text,
                maxLines = 2,
            )
            if (pill != null) {
                DsPill(text = pill, tone = DsPillTone.Neutral)
            }
        }
        if (rows.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(top = 15.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rows.forEach { row -> KvRow(row) }
            }
        }
        if (actions != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                content = actions,
            )
        }
    }
}

/** 稿子 `.kv` 一行：左侧 label、右侧省略的值。 */
@Composable
private fun KvRow(line: KvLine) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DsText(
            text = line.label,
            style = DsType.fieldLabel,
            color = dsColors.text3,
            maxLines = 1,
        )
        DsText(
            text = line.value,
            modifier = Modifier.weight(1f),
            style = if (line.mono) DsType.mono else DsType.fieldLabel,
            color = dsColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * 状态卡的指示灯：动作进行中换成品牌色（稿子 `.status-dot.is-busy` 就是这个语义）。
 *
 * 启动/停止/重连这种一次性动作**不加忙碌行、不转圈**：真机反馈那一行是凭空多出来的，
 * 改成「只有指示灯变色」，按钮保持禁用。
 */
@Composable
private fun statusIndicator(ui: UiState, idle: Color): Color =
    if (ui.busy == Busy.None) idle else dsColors.brand

/** 稿子 `.status-head` 前那颗圆点：运行/完成绿、未初始化/停止灰、进行中品牌色、失败红。 */
@Composable
private fun StatusDot(color: Color, size: Dp = 10.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
    )
}

/**
 * 稿子 `.server-option`（02 的两张服务器入口卡）：20 内边距、16 圆角；
 * 头部 40dp 图标块（12 圆角、fill 底）+ 17/24 标题 + 可选「当前」徽章 + 右侧状态；
 * 下面是说明、等宽地址与整宽动作按钮。当前项只多一圈 1px brand-line。
 */
@Composable
private fun ServerOptionCard(
    title: String,
    icon: Int,
    desc: String,
    mono: String?,
    badge: String? = null,
    status: Pair<String, Color>? = null,
    current: Boolean = false,
    action: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DsShapes.card)
            .background(dsColors.card)
            .then(
                if (current) {
                    Modifier.border(1.dp, dsColors.brandLine, DsShapes.card)
                } else {
                    Modifier
                },
            )
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(DsShapes.button)
                    .background(dsColors.fill),
                contentAlignment = Alignment.Center,
            ) {
                DsIcon(icon = icon, contentDescription = null, size = 22.dp, tint = dsColors.text)
            }
            DsText(
                text = title,
                style = DsType.pageTitle,
                color = dsColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge != null) {
                DsBadge(text = badge)
            }
            Spacer(Modifier.weight(1f))
            if (status != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    StatusDot(color = status.second, size = 6.dp)
                    DsText(
                        text = status.first,
                        style = DsType.optionStatus,
                        color = dsColors.text3,
                    )
                }
            }
        }
        DsText(
            text = desc,
            modifier = Modifier.padding(top = 12.dp),
            style = DsType.caption.copy(lineHeight = 20.sp),
            color = dsColors.text2,
        )
        if (mono != null) {
            DsText(
                text = mono,
                modifier = Modifier.padding(top = 6.dp),
                style = DsType.monoSmall,
                color = dsColors.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.padding(top = 16.dp)) { action() }
    }
}

/**
 * 09/10 的「本机维护」组：组标题 + 三行 64 高的双行行（账户 / 备份 / 主机参数）。
 * 副标题来自 ipc 的真实数据；拿不到时（普通 User 撞管理面、ipc 未登录）不编数字，行退化成单行。
 */
@Composable
private fun MaintenanceRows(
    facts: LocalFacts,
    onEvent: (UiEvent) -> Unit,
    topExtra: Dp = 12.dp,
) {
    val accounts = facts.accounts
    val accountSubtitle = accounts?.let { list ->
        val owner = list.firstOrNull { it.role == AccountRole.OWNER } ?: list.firstOrNull()
        if (owner == null) {
            null
        } else {
            tr(
                R.string.android_accounts_summary,
                "role" to roleLabel(owner.role),
                "count" to list.size,
            )
        }
    }
    val backupSubtitle = facts.backupCount?.let { count ->
        if (count == 0) {
            tr(R.string.android_no_backups_summary)
        } else {
            tr(R.string.android_backups_summary, "count" to count)
        }
    }
    Box(Modifier.padding(top = topExtra)) {
        DsSettingsGroup(title = tr(R.string.android_local_maintenance)) {
            DsSettingsRow(
                title = tr(R.string.android_local_accounts),
                subtitle = accountSubtitle,
                icon = R.drawable.ds_user,
                doubleLine = accountSubtitle != null,
                onClick = { onEvent(UiEvent.OpenServerAccounts) },
            )
            DsSettingsRow(
                title = tr(R.string.android_local_backups),
                subtitle = backupSubtitle,
                icon = R.drawable.ds_archive,
                doubleLine = backupSubtitle != null,
                onClick = { onEvent(UiEvent.OpenBackups) },
            )
            DsSettingsRow(
                title = tr(R.string.android_host_settings),
                subtitle = tr(R.string.android_host_summary),
                icon = R.drawable.ds_sliders,
                doubleLine = true,
                onClick = { onEvent(UiEvent.OpenHost) },
            )
        }
    }
}

@Composable
private fun roleLabel(role: AccountRole): String = when (role) {
    AccountRole.OWNER -> tr(R.string.android_role_owner)
    AccountRole.ADMIN -> tr(R.string.android_role_admin)
    AccountRole.USER -> tr(R.string.android_role_user)
}

/** 切换或添加服务器（稿子 `.settings-card.is-standalone`，与上方卡留 30）。 */
@Composable
private fun SwitchServerRow(onEvent: (UiEvent) -> Unit) {
    // 稿子 `.settings-card.is-standalone` 与上方卡留 30；壳的内容列已给 12。
    Box(Modifier.padding(top = DsDimens.settingsStandaloneGap - 12.dp)) {
        DsSettingsGroup {
            DsSettingsRow(
                title = tr(R.string.android_switch_or_add_server),
                icon = R.drawable.ds_swap,
                onClick = { onEvent(UiEvent.OpenPicker) },
            )
        }
    }
}
