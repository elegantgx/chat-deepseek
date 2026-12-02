package com.elegantgx.deepseek.ui.screens.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.ui.components.DsIconButton
import com.elegantgx.deepseek.ui.components.DsSmallOutlineButton
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.launch

/**
 * 43 站内浏览：App 顶栏 + 网页本身。
 *
 * 视觉按稿子的 56dp 网页顶栏：左 ✕、居中标题、右外部浏览器；内容是一个原生 WebView。
 * 这一屏没有自己的状态层动作：打开哪个地址由路由决定，关闭就是 [onClose] 一条出口。
 *
 * 返回键不在这里接管：43 的出口是「返回 → 42 / 37」，由状态机的 `Back` 决定，
 * 页面里再挂一个 BackHandler 只会和状态机抢同一件事。
 */
@Composable
fun BrowseScreen(url: String, title: String, onClose: () -> Unit) {
    val context = LocalContext.current
    // 合法性只算一次，WebView 首载与「用浏览器打开」共用同一个判据，
    // 避免出现「按钮在但点不动」或「按钮没了页面却照样加载」两种自相矛盾的画面。
    val safeUrl = remember(url) { browseUrlOrNull(url) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val fallbackTitle = stringResource(R.string.android_in_app_browse)
    val displayTitle = remember(title, safeUrl, fallbackTitle) {
        title.trim().takeIf { it.isNotEmpty() }
            ?: safeUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
    }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DsIconButton(
                    onClick = onClose,
                    icon = R.drawable.ds_close,
                    contentDescription = stringResource(R.string.close),
                    iconSize = 22.dp,
                )
                DsText(
                    text = displayTitle,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                    style = DsType.topBar,
                    color = dsColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                // 非法地址连入口都不给：网页在本机开不了，塞给外部浏览器也只会得到同样的错误。
                if (safeUrl != null) {
                    DsIconButton(
                        onClick = {
                            openInBrowser(context, safeUrl) { message ->
                                scope.launch { snackbar.showSnackbar(message) }
                            }
                        },
                        icon = R.drawable.ds_external,
                        contentDescription = stringResource(R.string.android_open_in_browser),
                        iconSize = 22.dp,
                    )
                } else {
                    Box(Modifier.size(44.dp))
                }
            }
            if (safeUrl == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DsText(
                        text = stringResource(R.string.android_invalid_url),
                        style = DsType.body,
                        color = dsColors.text,
                    )
                }
            } else {
                // 用 key 强制换地址时重建整棵子树：AndroidView 的 factory 只在节点创建时调用，
                // 不换 key 的话新 WebView 会建出来没人用，屏幕上仍是旧页。
                key(safeUrl) {
                    BrowsePage(
                        safeUrl = safeUrl,
                        onHint = { message -> scope.launch { snackbar.showSnackbar(message) } },
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/**
 * 网页本身。WebView 的全部设置与取舍都收在这一处，方便按验收结果逐条推翻：
 *
 * - JS 与 DOM storage 打开：服务端收录的网页大多靠脚本渲染正文、登录态放 localStorage，
 *   关掉就是整页白屏；
 * - `file` / `content` 访问关闭：网页不需要读本机文件，`content://` 还能摸到别的 App 的
 *   provider，站内浏览应当只是个纯网页视图；
 * - 不注册 `addJavascriptInterface`：网页不需要回调原生，而开了桥就是把任意网页的 JS
 *   直接接进本进程，风险与收益不对等；
 * - 不做下载与外部 scheme 跳转：那属于系统浏览器/下载器的事，这里只显示网页。
 *
 * 注意：网络安全策略（AndroidManifest 引的 `network_security_config`）只对回环放行明文，
 * 所以搜索来源里的 `http://` 站点（非 127.0.0.1/localhost）在 WebView 里会加载失败并落到
 * 错误态；顶栏「用浏览器打开」不受 App 的网络策略限制，是这类地址的退路。
 */
@Composable
private fun BrowsePage(safeUrl: String, onHint: (String) -> Unit) {
    val context = LocalContext.current
    var failed by remember(safeUrl) { mutableStateOf(false) }
    // remember(safeUrl) + 外层 key 双保险：换地址一定拿到新的 WebView，
    // 旧页的历史、JS 全局状态都不会被新地址复用。
    val webView = remember(safeUrl) {
        createBrowseWebView(
            context = context,
            onMainFrameError = { failed = true },
            onHint = onHint,
        )
    }

    DisposableEffect(webView) {
        // 首载放副作用里而不是 remember 里：组合阶段只做「造视图」，不发网络请求。
        webView.loadUrl(safeUrl)
        onDispose {
            // 离屏/页面销毁必须释放 WebView：它持有 Activity 与独立的渲染进程，
            // 不 destroy 就是实打实的泄漏。先摘出视图树再 destroy（框架要求先移除），
            // removeView 对已不是子视图的情况是 no-op，重复摘不会出错。
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
        if (failed) {
            // WebView 没有可用的「错误页」接口，错误态只能盖在它上面。
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DsText(
                    text = stringResource(R.string.android_page_load_failed),
                    style = DsType.body,
                    color = dsColors.text,
                    textAlign = TextAlign.Center,
                )
                DsSmallOutlineButton(
                    text = stringResource(R.string.retry),
                    onClick = {
                        failed = false
                        // reload 而不是重新 loadUrl：让 WebView 重发这次主文档请求，
                        // 不去覆盖网页重定向后自己走到的地址。
                        webView.reload()
                    },
                )
            }
        }
    }
}

/** 造一个只用于站内浏览的 WebView。拆成普通函数是为了让上面那个 Composable 只留生命周期。 */
private fun createBrowseWebView(
    context: Context,
    onMainFrameError: () -> Unit,
    onHint: (String) -> Unit,
): WebView = WebView(context).apply {
    settings.apply {
        // 原版网页需要脚本才能出正文，关掉等于白屏。
        javaScriptEnabled = true
        // 很多站点的登录态/偏好只在 localStorage，关掉会被跳「不支持的浏览器」。
        domStorageEnabled = true
        // 站内浏览只访问网络：本机文件与 content:// 都不该被网页读到。
        allowFileAccess = false
        allowContentAccess = false
        // loadWithOverviewMode / useWideViewPort 保持默认：3a-1 不定视口，
        // 宽高适配留到视觉阶段按真机再调。
    }

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // 返回 true = 拦下不加载。这里只放行 http/https，与首载同一判据：
            // intent://、tel:、mailto: 等继续加载会跳出 App（甚至被任意 scheme 唤起），
            // 一律就地拦掉，也不代为启动外部应用。
            return browseUrlOrNull(request.url.toString()) == null
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            // 只认主文档：图片/脚本/广告这些子资源失败时网页整体仍可读，
            // 拿它们盖「加载失败」只会把还能看的内容挡住。
            if (request.isForMainFrame) {
                onMainFrameError()
            }
        }
    }

    // 不接管下载：站内浏览是看网页，下载该由系统浏览器/下载器完成。
    // 不给提示的话用户只会看到「点了没反应」，所以只提示一句、不做事。
    setDownloadListener(DownloadListener { _, _, _, _, _ ->
        onHint(context.getString(R.string.android_download_unsupported))
    })
}

/**
 * 交给系统浏览器打开。
 *
 * 用 [Context.startActivity] 而不是 `LocalUriHandler`：这里要的正是「站外打开」，
 * 方便用户下载、转存或换一个浏览器。
 */
private fun openInBrowser(context: Context, url: String, onUnavailable: (String) -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    // LocalContext 正常就是 Activity；但被主题等包装过的 Context 从非 Activity 启动
    // 必须带 NEW_TASK。按实际类型决定，不无脑加，免得 Activity 场景多开一个 task。
    if (context !is Activity) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (error: ActivityNotFoundException) {
        // 精简 ROM 可能没有任何应用能处理网页：不能崩，给一句中文提示即可。
        onUnavailable(context.getString(R.string.android_no_browser))
    }
}
