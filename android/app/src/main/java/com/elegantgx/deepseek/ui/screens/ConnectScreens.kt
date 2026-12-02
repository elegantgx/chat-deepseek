package com.elegantgx.deepseek.ui.screens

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
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.connection.displayOrigin
import com.elegantgx.deepseek.data.connection.label
import com.elegantgx.deepseek.data.net.ServerTarget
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
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSecondaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 连接链（01–06、08–10、14/44、16/46、18/19/45、47）的换装表现层。
 *
 * 结构、层次、信息密度按 `docs/android/mockups/screens/{launch,server-*}.html` 与
 * `mockup.css`；颜色/字号/圆角/关键尺寸一律走 `DsColors`/`DsType`/`DsShapes`/`DsDimens`
 * 与共享组件（`DsForms`/`DsComponents`/`ScreenScaffold`）。
 *
 * **交互不动**：事件名、按钮数量、读到的字段与函数签名都保持 3a-1 的样子
 *（`AppRoot` 直接调用这些函数），这里只换皮。
 *
 * 用到的稿件结构（`mockup.css` 的类）在本文件的一对一落点：
 * - `.status-card`/`.status-head`/`.status-dot`/`.status-text`/`.kv-list`/`.kv`
 *   → [SystemStatusCard] + [KvRow]；
 * - `.settings-group`/`.settings-card`/`.settings-row` → `DsSettingsGroup`/`DsSettingsRow`；
 * - `.server-option`/`.opt-*` → [ServerOptionCard]；
 * - `.form-card`/`.field-label`/`.field`/`.field-hint` → `DsFormCard` + `DsField`；
 * - `.loop-note` → `DsNote`；`.pill-field` → `DsPillField`；`.modal` → `DsConfirmDialog`；
 * - `.login-page`/`.auth-appbar`/`.login-body`/`.login-server` → [AuthPage]。
 *
 * 稿子里有、但当前数据层/文案层还拿不到的东西（版本号以外的服务端元数据、维护行副标题、
 * 初始化步骤文案等）统一在交付汇报里列缺口，不在屏里自造。
 */

// ---------- 01 首次启动 ----------

@Composable
fun LaunchScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 冷启动期间还不知道该去哪一屏（Bootstrapping）：只画品牌鲸鱼，不给一个「可能点错」的入口。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(dsColors.bg),
        contentAlignment = Alignment.Center,
    ) {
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
}

// ---------- 02 切换或添加服务器 ----------

@Composable
fun PickerScreen(ui: UiState, info: ConnectionInfo, onEvent: (UiEvent) -> Unit) {
    val target = info.target
    val localCurrent = target is ServerTarget.Local
    val remote = target as? ServerTarget.Remote
    // 稿子的「当前」徽章只说站的是哪台：显示名来自 ConnectionInfo，不额外读路由。
    val currentLabel = info.serverLabel?.let { tr(R.string.android_current_server, "server" to it.text()) }
    ScreenScaffold(tr(R.string.android_server), ui, onEvent) {
        ServerOptionCard(
            title = tr(R.string.android_local),
            icon = R.drawable.ds_phone,
            desc = tr(R.string.android_local_detail),
            // 稿子的 `.opt-mono` 是「127.0.0.1 · 无需网络」；「无需网络」这半句还没有文案，
            // 先只在确实连着本机时显示真实监听地址。
            mono = (target as? ServerTarget.Local)?.listen,
            badge = if (localCurrent) currentLabel else null,
            current = localCurrent,
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_connect_local),
                onClick = { onEvent(UiEvent.PickLocal) },
                enabled = ui.busy == Busy.None,
            )
        }
        ServerOptionCard(
            title = tr(R.string.android_remote),
            icon = R.drawable.ds_globe,
            desc = tr(R.string.android_remote_detail),
            mono = remote?.origin,
            badge = if (remote != null) currentLabel else null,
            current = remote != null,
        ) {
            DsGhostButton(
                text = tr(R.string.android_connect_remote),
                onClick = { onEvent(UiEvent.PickRemote) },
                enabled = ui.busy == Busy.None,
            )
        }
        // 稿子 `.picker-notes`：远程维护提示还没有文案；本机在跑时用它自己的状态句代替。
        if (ui.localRunning) {
            DsText(
                text = tr(R.string.android_local_service_running),
                modifier = Modifier.padding(start = 20.dp),
                style = DsType.small,
                color = dsColors.text3,
            )
        }
    }
}

// ---------- 03 本机未初始化 ----------

@Composable
fun ServerUninitScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_local), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_local_not_initialized),
            dot = dsColors.dotMute,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(null),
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
fun ServerPreparingScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 忙碌条由壳画；这一屏本身只说明「正在初始化、不要走开」，动作按钮按稿变灰。
    ScreenScaffold(tr(R.string.android_local), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_initializing),
            dot = dsColors.brand,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(null),
        ) {
            // 稿子 `.btn.is-disabled` 是灰底灰字（不是主按钮的半透明蓝），用禁用的次要按钮表达。
            DsSecondaryButton(
                text = tr(R.string.android_initializing),
                onClick = {},
                modifier = Modifier.weight(1f),
                enabled = false,
            )
        }
        DsNote(tr(R.string.android_local_init_progress))
    }
}

// ---------- 05 本机初始化失败 ----------

@Composable
fun ServerFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 失败原因（稿子 `.loop-note.is-danger`）由壳顶部的错误行承担，避免同一句红字出现两次。
    ScreenScaffold(tr(R.string.android_local), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_local_start_failed),
            dot = dsColors.danger,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(null),
        ) {
            DsPrimaryButton(
                text = tr(R.string.retry),
                onClick = { onEvent(UiEvent.RetryInit) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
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
    ScreenScaffold(tr(R.string.android_create_local_account), ui, onEvent) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DsPillField(
                value = user,
                onValueChange = { user = it },
                placeholder = tr(R.string.login_username),
                enabled = ui.busy == Busy.None,
                // 07 的字段错误渲染：用户名框红描边（服务端只回「创建失败」，指不出是哪一个）。
                error = ui.error != null,
            )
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
        }
        if (mismatch) {
            DsFormMessage(
                text = tr(R.string.android_password_mismatch),
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        // 稿子 `.pill-hint`：「这个账户用来登录本机服务，密码至少 8 位。」还没有文案，
        // 先用现有的「账户只存在本机」这句（同一段说明的位置）。
        DsText(
            text = tr(R.string.android_local_account_only),
            modifier = Modifier.padding(start = 4.dp),
            style = DsType.small,
            color = dsColors.text3,
        )
        // 07 就是这一屏的字段错误渲染：按钮禁用，而不是按下去才说不行。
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

// ---------- 08 初始化完成（不停留，自动进 09） ----------

@Composable
fun ServerReadyScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 08 不停留：落上来就自动进 09，所以按 3a-1 的约定不给返回入口（壳的 back=false）。
    ScreenScaffold(tr(R.string.android_local), ui, onEvent, back = false) {
        SystemStatusCard(
            status = tr(R.string.android_setup_complete),
            dot = dsColors.green,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(null),
        )
        DsNote(tr(R.string.android_account_created_starting))
    }
}

// ---------- 09 本机已停止 ----------

@Composable
fun ServerStoppedScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_local), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_local_service_stopped),
            dot = dsColors.dotMute,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(info),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_start_service),
                onClick = { onEvent(UiEvent.StartService) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        DsNote(tr(R.string.android_local_service_stopped_body))
        // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
        MaintenanceRows(onEvent)
        SwitchServerRow(onEvent)
    }
}

// ---------- 10 本机运行中 ----------

@Composable
fun ServerLocalScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_local), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_local_service_running_title),
            dot = dsColors.green,
            pill = tr(R.string.android_builtin_backend),
            rows = localServerRows(info),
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
        MaintenanceRows(onEvent)
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_local_detail))
    }
}

// ---------- 14 远程探活（15 是它的错误渲染） ----------

@Composable
fun HealthzScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var origin by rememberSaveable { mutableStateOf(ui.server.displayOrigin().orEmpty()) }
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent) {
        DsFormCard {
            DsField(
                value = origin,
                onValueChange = { origin = it },
                label = tr(R.string.android_server_address),
                placeholder = "https://chat.example.com",
                // 稿子 `.field-hint` 是「填完整地址，不要带 /api/v1」，这句还没有文案，
                // 先用现有的探活说明占同一个位置。
                hint = tr(R.string.android_healthz_subtitle),
                enabled = ui.busy == Busy.None,
                keyboardType = KeyboardType.Uri,
            )
        }
        // 15 就是这一屏的错误渲染：红字在壳顶部，地址框原地改，再测一次。
        Box(Modifier.padding(top = 4.dp)) {
            WideButton(tr(R.string.android_test_connection), ui, enabled = origin.isNotBlank()) {
                onEvent(UiEvent.SubmitOrigin(origin))
            }
        }
    }
}

// ---------- 44 探活成功 ----------

@Composable
fun HealthzOkScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent) {
        DsFormCard {
            // 只读地址：稿子 `.field` 是展示用的等宽行，DsField 的 readOnly 就是它。
            DsField(
                value = ui.server.displayOrigin().orEmpty(),
                onValueChange = {},
                label = tr(R.string.android_server_address),
                readOnly = true,
            )
            DsNote(
                text = tr(R.string.android_healthz_ok_body),
                tone = DsMessageTone.Success,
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
        serverIcon = R.drawable.ds_globe,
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
    )
}

@Composable
private fun LoginBody(
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
    server: String,
    serverIcon: Int,
) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    AuthPage(onEvent) {
        // 稿子 `.auth-title`：25/32 SemiBold 居中；字号 token 只有 24/30 的 status。
        DsText(
            text = tr(R.string.login_action),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 44.dp),
            style = DsType.status,
            color = dsColors.text,
            textAlign = TextAlign.Center,
        )
        // 稿子 `.login-server`：56 高胶囊、fill2 底、图标 + 等宽地址 + 绿点「已连接」。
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
            DsIcon(icon = serverIcon, contentDescription = null, size = 20.dp, tint = dsColors.text)
            DsText(
                text = server,
                modifier = Modifier.weight(1f),
                style = DsType.mono,
                color = dsColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            StatusDot(color = dsColors.green, size = 6.dp)
            // 稿子是「已连接」，这句短文案还没有；先用「连接成功」占位。
            DsText(
                text = tr(R.string.android_connect_success),
                style = DsType.small,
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
        // 忙碌时壳的忙碌行在别的屏顶部；登录页没有壳，贴在按钮下面给同样的反馈。
        Box(Modifier.padding(top = 12.dp)) { BusyRow(ui.busy) }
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
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_connect_success),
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
fun RemoteOfflineScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_remote_offline),
            dot = dsColors.danger,
            pill = tr(R.string.android_remote),
            // 19 的函数签名只拿得到 UiState：地址从路由取，账户行没有数据来源。
            rows = remoteServerRows(ui.server.displayOrigin(), null),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_connect),
                onClick = { onEvent(UiEvent.Connect) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_remote_detail))
    }
}

// ---------- 45 远程重连失败 ----------

@Composable
fun RemoteFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 稿子的失败原因行（`.loop-note.is-danger`）由壳顶部错误行承担，避免同一句红字出现两次。
    ScreenScaffold(tr(R.string.android_remote), ui, onEvent) {
        SystemStatusCard(
            status = tr(R.string.android_connect_failed),
            dot = dsColors.danger,
            pill = tr(R.string.android_remote),
            rows = remoteServerRows(ui.server.displayOrigin(), null),
        ) {
            DsPrimaryButton(
                text = tr(R.string.android_reconnect),
                onClick = { onEvent(UiEvent.Reconnect) },
                modifier = Modifier.weight(1f),
                enabled = ui.busy == Busy.None,
            )
        }
        SwitchServerRow(onEvent)
        DsNote(tr(R.string.android_remote_detail))
    }
}

// ---------- 47 退出登录确认 ----------

@Composable
fun LogoutDialog(ui: UiState, onEvent: (UiEvent) -> Unit) {
    DsConfirmDialog(
        title = tr(R.string.logout),
        body = tr(R.string.android_logout_body),
        confirmText = tr(R.string.logout),
        onConfirm = { onEvent(UiEvent.ConfirmLogout) },
        onDismiss = { onEvent(UiEvent.CancelDialog) },
        danger = true,
    )
}

/**
 * 还没接的页面。**只有从界面上点不到的路由才会落在这里**：接了哪屏就从
 * [com.elegantgx.deepseek.ui.AppRoot] 里拿走一条分支。它存在的意义是不让
 * 「点了没反应」变成默认行为——真落进来了，至少能一眼看出是哪一屏没做。
 *
 * 2026-12-02 起 45 个路由都有界面，**没有任何路由会落在这里**；保留它是给以后新增路由
 * 留一个「先能进、再补界面」的过渡位（`AppRoot` 的 when 没有 else，新路由不加分支编不过）。
 */
@Composable
fun TodoScreen(route: Route, ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(route.label(), ui, onEvent) {
        DsText(
            text = tr(R.string.android_todo_unimplemented, "route" to route.label()),
            style = DsType.body,
            color = dsColors.text,
        )
    }
}

// =================================================================================================
// 稿件里的共同块（只在连接组用，所以留在本文件；跨组复用时再提到 ui/components）
// =================================================================================================

/**
 * 稿子 `.status-card`：白卡 16 圆角、内边距 16/17；首行 = 10dp 状态点 + 24/30 状态字 + 右侧
 * 状态胶囊；下面是 `.kv-list`（label 13/18 text3 左、值 12.5 等宽右对齐、行距 10），
 * 底部可选一行等宽按钮（间距 10）。
 */
@Composable
private fun SystemStatusCard(
    status: String,
    dot: Color,
    pill: String? = null,
    rows: List<Pair<String, String>> = emptyList(),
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
                rows.forEach { (label, value) -> KvRow(label = label, value = value) }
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

/** 稿子 `.kv` 一行：左侧 label、右侧省略的等保值。 */
@Composable
private fun KvRow(label: String, value: String, mono: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DsText(
            text = label,
            style = DsType.fieldLabel,
            color = dsColors.text3,
            maxLines = 1,
        )
        DsText(
            text = value,
            modifier = Modifier.weight(1f),
            style = if (mono) DsType.mono else DsType.fieldLabel,
            color = dsColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

/** 本机状态卡的「事实」行：监听地址 + 版本（服务端版本与 App 同源，取 BuildConfig）。 */
@Composable
private fun localServerRows(info: ConnectionInfo?): List<Pair<String, String>> {
    val listen = (info?.target as? ServerTarget.Local)?.listen ?: tr(R.string.android_not_started)
    return listOf(
        tr(R.string.android_fact_listen) to listen,
        tr(R.string.android_version) to BuildConfig.VERSION_NAME,
    )
}

/** 远程状态卡的「事实」行：地址、账户、API Key（19/45 拿不到 info 时只剩地址）。 */
@Composable
private fun remoteServerRows(address: String?, info: ConnectionInfo?): List<Pair<String, String>> {
    val rows = mutableListOf(tr(R.string.android_fact_address) to (address ?: "-"))
    val account = info?.username?.takeIf { it.isNotBlank() }
    if (account != null) {
        rows += tr(R.string.android_fact_account) to account
    }
    if (info != null) {
        rows += "API Key" to if (info.hasApiKey) {
            tr(R.string.android_configured)
        } else {
            tr(R.string.android_not_configured)
        }
    }
    return rows
}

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
 * 头部 40dp 图标块（12 圆角、fill 底）+ 17/24 标题 + 可选「当前」徽章（DsBadge）；
 * 下面是说明、等宽地址与整宽动作按钮。当前项只多一圈 1px brand-line。
 */
@Composable
private fun ServerOptionCard(
    title: String,
    icon: Int,
    desc: String,
    mono: String?,
    badge: String? = null,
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
                modifier = Modifier.weight(1f, fill = false),
                style = DsType.pageTitle,
                color = dsColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge != null) {
                DsBadge(text = badge)
            }
        }
        DsText(
            text = desc,
            modifier = Modifier.padding(top = 12.dp),
            style = DsType.caption,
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
 * 09/10 的「本机维护」组。组标题（稿子「本机维护」）与每行副标题（所有者人数、备份数、
 * 监听 · API 地址 · 目录）都还没有文案/数据来源，先只画标题行；缺的东西在汇报里列出。
 */
@Composable
private fun MaintenanceRows(
    onEvent: (UiEvent) -> Unit,
    topPadding: Dp = DsDimens.settingsGroupGap - 12.dp,
) {
    Box(Modifier.padding(top = topPadding)) {
        DsSettingsGroup {
            // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
            DsSettingsRow(
                title = tr(R.string.android_local_accounts),
                icon = R.drawable.ds_user,
                onClick = { onEvent(UiEvent.OpenServerAccounts) },
            )
            DsSettingsRow(
                title = tr(R.string.android_local_backups),
                icon = R.drawable.ds_archive,
                onClick = { onEvent(UiEvent.OpenBackups) },
            )
            DsSettingsRow(
                title = tr(R.string.android_host_settings),
                icon = R.drawable.ds_sliders,
                onClick = { onEvent(UiEvent.OpenHost) },
            )
        }
    }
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
