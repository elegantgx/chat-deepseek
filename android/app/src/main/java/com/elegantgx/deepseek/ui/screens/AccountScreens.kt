package com.elegantgx.deepseek.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.auth.AccountRules
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsSpinner
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.components.rememberAvatarBitmap
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * 27–29 账号管理（稿子 `account-manage` / `account-username` / `account-password`）。
 *
 * 三屏都作用在**当前连接的服务器**上：本机改的是本机 `chat.db` 里的账户，远程改的是那台
 * 服务端的账户。所以这里只发 `/api/v1`，不碰 `ipc`——20/21 才是管理面。
 *
 * 27 是「大头像 + 两张卡 + 一句说明」；28/29 是单输入页：胶囊输入框 + 提示 + 52 高胶囊主按钮，
 * 与连接组的登录页共用同一套形态（`.pill-field` / `.pill-submit`）。
 */

@Composable
fun AccountManageScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 上传与清除共用同一个忙碌态：它们动的是服务端同一份头像，不能并行。
    var working by remember { mutableStateOf(false) }
    // 失败只贴一句红字（稿子没有这个位置）；数据层只产 UiText，拼接文案在界面层做。
    var uploadError by remember { mutableStateOf<UiText?>(null) }
    var removeOpen by remember { mutableStateOf(false) }
    var removeError by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        // 只要图片、单张：系统图片选择器自带降级，不需要存储权限。
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) {
            // 用户在系统选择器里取消，不是错误。
            return@rememberLauncherForActivityResult
        }
        working = true
        uploadError = null
        scope.launch {
            try {
                // 解码/裁切/压 WebP 都在 IO 上：128px 的成图很小，但原图可能是 20MB 的照片。
                val dataUrl = withContext(Dispatchers.IO) { readAvatarDataUrl(context, uri) }
                runtime.updateAvatar(dataUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    uploadError = e.avatarFailureText()
                }
            } finally {
                working = false
            }
        }
    }

    val openPicker: () -> Unit = {
        if (!working) {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    ScreenScaffold(
        title = tr(R.string.android_account_manage),
        ui = ui,
        onEvent = onEvent,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 稿子 `.profile`：72 头像 + 用户名，整体居中，上留 24。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Avatar(
                    initial = info.username,
                    avatar = info.avatar,
                    working = working,
                    onClick = openPicker,
                    // 没有头像时不提供移除：没有东西可清，长按不该弹一个空动作的弹窗。
                    onLongClick = {
                        if (info.avatar.isNotBlank() && !working) {
                            removeError = null
                            removeOpen = true
                        }
                    },
                )
                DsText(
                    text = info.username.ifBlank { tr(R.string.android_not_signed_in) },
                    // 稿子 `.profile-name`：20/26 SemiBold。
                    style = DsType.profileName,
                    color = dsColors.text,
                    maxLines = 1,
                )
            }

            // 失败贴着头像显示；下一次点击头像即重试，不需要额外的按钮。
            val message = uploadError
            if (message != null) {
                DsFormMessage(
                    text = message.text(),
                    modifier = Modifier.padding(top = 12.dp),
                    tone = DsMessageTone.Error,
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = stringResource(R.string.login_username),
                    icon = R.drawable.ds_user,
                    onClick = { onEvent(UiEvent.OpenUsername) },
                )
                DsSettingsRow(
                    title = stringResource(R.string.login_password),
                    icon = R.drawable.ds_key,
                    onClick = { onEvent(UiEvent.OpenPassword) },
                )
            }

            Spacer(modifier = Modifier.height(30.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = tr(R.string.android_switch_user),
                    icon = R.drawable.ds_swap,
                    onClick = { onEvent(UiEvent.SwitchUser) },
                )
            }

            DsNote(text = tr(R.string.android_account_local_note), topPadding = 24.dp)
        }
    }

    // 长按头像 → 移除确认：空串 = 清除，只动服务器上的头像，不动用户名/密码。
    if (removeOpen) {
        DsConfirmDialog(
            title = stringResource(R.string.android_avatar_remove_title),
            body = stringResource(R.string.android_avatar_remove_body),
            confirmText = stringResource(R.string.android_remove),
            danger = true,
            working = working,
            confirmEnabled = !working,
            error = removeError,
            onDismiss = {
                if (!working) {
                    removeOpen = false
                    removeError = null
                }
            },
            onConfirm = {
                working = true
                removeError = null
                scope.launch {
                    try {
                        runtime.updateAvatar("")
                        removeOpen = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (e is ApiException && e.isSessionExpired()) {
                            removeOpen = false
                            onEvent(UiEvent.AuthExpired)
                        } else {
                            removeError = e.avatarFailureText().resolve(context)
                        }
                    } finally {
                        working = false
                    }
                }
            },
        )
    }
}

private val AVATAR_SIZE = 72.dp

/**
 * 27 的头像（稿子 `.avatar-lg` + `.badge`）：72dp 品牌圆、右下角 26dp 相机圆标。
 *
 * 有服务端头像时画真实圆形图片（data URL → bytes → BitmapFactory；解不出来回退首字母），
 * 没有时保持品牌底 + 首字母。点击/角标 = 换头像，长按 = 移除（由调用方决定弹不弹）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Avatar(
    initial: String,
    avatar: String,
    working: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val image = rememberAvatarBitmap(avatar)
    val changeLabel = stringResource(R.string.android_avatar_change)
    Box(
        modifier = Modifier
            // 角标压出头像 3dp，外层给足 75：超出的部分才不会在命中测试里被裁掉。
            .size(AVATAR_SIZE + 3.dp)
            .semantics { contentDescription = changeLabel },
    ) {
        Box(
            // 点击层只覆盖 72 的圆，而且要在 clip 之后：不然按压水波纹按节点矩形画，
            // 头像上会闪出一个灰色方块（真机反馈的「换头像时出现灰色矩形框」）。
            modifier = Modifier
                .size(AVATAR_SIZE)
                .clip(CircleShape)
                .background(dsColors.brand)
                .combinedClickable(
                    enabled = !working,
                    role = Role.Button,
                    onClickLabel = changeLabel,
                    onLongClickLabel = stringResource(R.string.android_avatar_remove_title)
                        .takeIf { avatar.isNotBlank() },
                    onLongClick = onLongClick,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    modifier = Modifier
                        .size(AVATAR_SIZE)
                        .clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            } else {
                DsText(
                    text = initial.trim().firstOrNull()?.uppercase() ?: "?",
                    // 稿子 `.avatar-lg`：32sp SemiBold 白字。
                    style = DsType.status.copy(fontSize = 32.sp, lineHeight = 32.sp),
                    color = dsColors.onBrand,
                )
            }
        }
        if (working) {
            // 上传中：盖一层暗色 + 转圈；交互已在 combinedClickable 里禁用。
            Box(
                modifier = Modifier
                    .size(AVATAR_SIZE)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                DsSpinner(size = 22.dp, color = dsColors.onBrand)
            }
        } else {
            // 稿子 `.avatar-lg .badge`：26dp card 底圆 + 1px 边框、14dp 相机图标。
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(dsColors.card)
                    .border(1.dp, dsColors.border, CircleShape)
                    .clickable(enabled = !working, role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ds_camera),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    colorFilter = ColorFilter.tint(dsColors.text),
                )
            }
        }
    }
}

// ---- 头像图片管线：对齐 Web `src/utils/avatar.ts`（中心裁正方形 → 128px → WebP 0.9 data URL）----

private const val AVATAR_EDGE_PX = 128
private const val AVATAR_WEBP_QUALITY = 90
private const val AVATAR_MAX_FILE_BYTES = 20 * 1024 * 1024

/** 采样后短边至少留这么多：够裁 128，又不用把 20MB 原图整个解进内存。 */
private const val AVATAR_SAMPLE_MIN_EDGE = 256

/** 本地选图失败：文案在数据层就定好，界面只负责显示（与 UiText 的约定一致）。 */
private class AvatarPickException(val text: UiText) : Exception()

/** 读系统选择器给的图并压缩成 data URL；失败抛 [AvatarPickException]（文案可直接给用户）。 */
private fun readAvatarDataUrl(context: Context, uri: Uri): String {
    val bytes = try {
        readPickedImageBytes(context, uri)
    } catch (e: AvatarPickException) {
        throw e
    } catch (e: Exception) {
        throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    }
    val source = decodePickedImage(bytes)
        ?: throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    val square = cropCenterSquare(source)
    val scaled = if (square.width == AVATAR_EDGE_PX && square.height == AVATAR_EDGE_PX) {
        square
    } else {
        Bitmap.createScaledBitmap(square, AVATAR_EDGE_PX, AVATAR_EDGE_PX, true)
    }
    val encoded = ByteArrayOutputStream()
    if (!scaled.compress(avatarWebpFormat(), AVATAR_WEBP_QUALITY, encoded)) {
        throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    }
    return "data:image/webp;base64," + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP)
}

/**
 * 按 Web 的 20MiB 上限流式读取：超过上限立刻停，不把巨图整个读进内存；
 * MIME 明确不是图片时早点拒绝（文件选择器里可能混进别的类型）。
 */
private fun readPickedImageBytes(context: Context, uri: Uri): ByteArray {
    val mime = context.contentResolver.getType(uri)
    if (mime != null && !mime.startsWith("image/")) {
        throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    }
    val input = context.contentResolver.openInputStream(uri)
        ?: throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    return input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) {
                break
            }
            total += read
            if (total > AVATAR_MAX_FILE_BYTES) {
                throw AvatarPickException(UiText.res(R.string.android_avatar_too_large))
            }
            output.write(buffer, 0, read)
        }
        output.toByteArray()
    }
}

/** 先读尺寸算采样倍率再解码：手机照片全尺寸解会直接 OOM。 */
private fun decodePickedImage(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = avatarSampleSize(bounds.outWidth, bounds.outHeight)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** 只降到「短边仍 ≥ [AVATAR_SAMPLE_MIN_EDGE]」：后面还要缩到 128，采太狠会糊。 */
private fun avatarSampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (minOf(width, height) / (sample * 2) >= AVATAR_SAMPLE_MIN_EDGE) {
        sample *= 2
    }
    return sample
}

/** 从中心裁正方形（与 Web `drawImage` 的偏移一致），横图竖图都不变形。 */
private fun cropCenterSquare(source: Bitmap): Bitmap {
    val edge = minOf(source.width, source.height)
    if (edge <= 0) {
        throw AvatarPickException(UiText.res(R.string.android_avatar_invalid))
    }
    if (edge == source.width && edge == source.height) {
        return source
    }
    return Bitmap.createBitmap(
        source,
        (source.width - edge) / 2,
        (source.height - edge) / 2,
        edge,
        edge,
    )
}

/**
 * WebP 质量 90（对齐 Web 的 `toDataURL('image/webp', 0.9)`）。
 * API 30 起用 `WEBP_LOSSY`；老系统上已废弃的 `WEBP` 才是有损。
 */
private fun avatarWebpFormat(): Bitmap.CompressFormat =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Bitmap.CompressFormat.WEBP_LOSSY
    } else {
        legacyWebpFormat()
    }

@Suppress("DEPRECATION")
private fun legacyWebpFormat(): Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP

/**
 * 头像失败的文案：本地管线（过大/格式不对）直接带 UiText；服务端按 `code`/状态码翻
 * （413 `avatar_too_large`、400 `invalid_avatar`）；网络错误沿用全局那句；其余走 [failureText]。
 */
private fun Throwable.avatarFailureText(): UiText = when {
    this is AvatarPickException -> text
    this is ApiException && (status == 413 || code == "avatar_too_large") ->
        UiText.res(R.string.android_avatar_too_large)
    this is ApiException && (status == 400 || code == "invalid_avatar") ->
        UiText.res(R.string.android_avatar_invalid)
    this is ApiException && isNetwork -> UiText.res(R.string.android_network_failed)
    else -> failureText()
}

@Composable
fun AccountUsernameScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var value by rememberSaveable { mutableStateOf(info.username) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    val trimmed = value.trim()
    val invalid = AccountRules.usernameError(trimmed)
    val changed = trimmed != info.username
    // 输入框空着时不额外骂一句「不能为空」：禁用确认已经说明问题了。
    val message: UiText? = if (value.isEmpty()) error else invalid ?: error

    ScreenScaffold(title = stringResource(R.string.login_username), ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsPillField(
                value = value,
                onValueChange = {
                    value = it
                    error = null
                },
                enabled = !working,
                error = message != null,
            )
            // 稿子 `.form-error` / `.pill-hint`：都在输入框下 12、左缩进 4。
            if (message != null) {
                DsFormMessage(
                    text = message.text(),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    tone = DsMessageTone.Error,
                )
            } else {
                DsText(
                    text = tr(R.string.android_username_hint),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    style = DsType.fieldHint,
                    color = dsColors.text3,
                )
            }
            // 稿子 `.pill-hint + .pill-submit` 是 20；换成 `.form-error` 时是 28。
            Spacer(modifier = Modifier.height(if (message != null) 28.dp else 20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
                    working = true
                    error = null
                    scope.launch {
                        try {
                            runtime.changeUsername(trimmed)
                            onEvent(UiEvent.SubmitUsername)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (e is ApiException && e.isSessionExpired()) {
                                onEvent(UiEvent.AuthExpired)
                            } else {
                                error = e.failureText()
                            }
                        } finally {
                            working = false
                        }
                    }
                },
                enabled = invalid == null && changed && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}

@Composable
fun AccountPasswordScreen(
    ui: UiState,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 密码只进 remember，不进 saved state：它没有跨进程重建的价值，只有被写进 Bundle 的风险。
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    val invalid = AccountRules.passwordError(next)
    val mismatch = AccountRules.confirmError(next, confirm)
    val ready = current.isNotEmpty() &&
        invalid == null &&
        confirm.isNotEmpty() &&
        mismatch == null
    // 只在用户动过新密码之后才提示，免得一进屏就红着。
    val message = when {
        next.isNotEmpty() && invalid != null -> invalid
        confirm.isNotEmpty() && mismatch != null -> mismatch
        else -> error
    }

    ScreenScaffold(title = stringResource(R.string.login_password), ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsPillField(
                value = current,
                onValueChange = { current = it; error = null },
                placeholder = stringResource(R.string.account_current_password),
                enabled = !working,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            Spacer(modifier = Modifier.height(12.dp))
            DsPillField(
                value = next,
                onValueChange = { next = it; error = null },
                placeholder = tr(R.string.android_new_password),
                enabled = !working,
                error = next.isNotEmpty() && invalid != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            Spacer(modifier = Modifier.height(12.dp))
            DsPillField(
                value = confirm,
                onValueChange = { confirm = it; error = null },
                placeholder = stringResource(R.string.account_confirm_password),
                enabled = !working,
                error = confirm.isNotEmpty() && mismatch != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            if (message != null) {
                DsFormMessage(
                    text = message.text(),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    tone = DsMessageTone.Error,
                )
            }
            DsText(
                text = tr(R.string.android_password_note),
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                style = DsType.fieldHint,
                color = dsColors.text3,
            )
            // 稿子 `.pill-hint + .pill-submit` 是 20；换成 `.form-error` 时是 28。
            Spacer(modifier = Modifier.height(if (message != null) 28.dp else 20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
                    working = true
                    error = null
                    scope.launch {
                        try {
                            runtime.changePassword(current, next)
                            onEvent(UiEvent.SubmitPassword)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (e is ApiException && e.isSessionExpired()) {
                                onEvent(UiEvent.AuthExpired)
                            } else {
                                error = e.failureText()
                            }
                        } finally {
                            working = false
                        }
                    }
                },
                enabled = ready && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}
