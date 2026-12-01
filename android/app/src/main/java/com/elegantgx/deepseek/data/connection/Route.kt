package com.elegantgx.deepseek.data.connection

/**
 * 一屏一个对象，名字照抄 `docs/android/mockups/screens/` 下每张稿子的文件名。
 *
 * 不另起一套「连接状态」名字，是因为「代码状态」和「设计稿」只要有两套名字，
 * 早晚会漂：多一个状态没人发现，少一个状态要到真机才看见。对象名等于稿子名，
 * 对着 `docs/android-product.md` §8.1 那张出口表能一行一行对。
 *
 * 07 / 15 / 17 不在这里：它们是 06 / 14 / 16 的**错误渲染**，同一屏换文案，
 * 不占路由。要判「现在是不是错误态」看 `UiState.error`。
 *
 * **服务器是屏的属性，不是 `UiState` 的属性**（2026-11-30 改）。以前
 * `UiState.origin: String?` 一个可空字段同时表示「本机」和「还没选」，于是
 * 「本机屏 + 远程地址」这种自相矛盾的状态**能被构造出来**，真机上就串了台
 * （46 上输本机密码、请求打到远程）。现在分三类：
 *
 * - [LocalRoute]：本机屏，**没有地方存地址**，想串也串不了；
 * - [RemoteRoute]：远程屏，[RemoteRoute.origin] 是必填构造参数，**不可能没有地址**；
 * - 通用屏：带一个 [Server]，用 `Local` / `Remote(地址)` 明确说出站在哪台上。
 *
 * 于是「本机屏带着远程地址」在类型上就写不出来，不再靠约定和测试兜底。
 */
sealed interface Route {
    /** 这一屏站在哪台服务器上；`null` = 还没选（只有 01/02/03/14，它们不属于任何一台）。 */
    val server: Server?

    /** 只在本机语境成立的屏。地址没有落脚点，是这条设计的关键。 */
    sealed interface LocalRoute : Route {
        override val server: Server get() = Server.Local
    }

    /** 只在远程语境成立的屏。[origin] 必填。 */
    sealed interface RemoteRoute : Route {
        val origin: String
        override val server: Server get() = Server.Remote(origin)
    }

    /** 01 首次启动：只在这台机器还没有任何可用服务器时出现。 */
    data object Launch : Route {
        override val server: Server? get() = null
    }

    /**
     * 02 切换或添加服务器。首次进来只有「连接本机 / 连接远程」，日常有「当前」徽章。
     *
     * [current] 是「**从哪台切走**」：本屏不属于任何一台（所以 [server] 永远是 null），
     * 但换服务器时要靠它决定收尾动作——从远程切走要先关掉那个会话。
     * 它和 `server` 是两个问题，别合并成一个可空值，那正是这轮重构要清掉的老毛病。
     */
    data class Picker(val current: Server?) : Route {
        override val server: Server? get() = null
    }

    /** 14 远程探活（填地址 + 测试连接）。15 是它的错误渲染。地址在这一屏还只是输入框里的字。 */
    data object Healthz : Route {
        override val server: Server? get() = null
    }

    // ---------- 03–10、20–26、46：本机 ----------

    /** 03 本机未初始化。 */
    data object ServerUninit : LocalRoute

    /** 04 本机准备中：三步条的前两步。 */
    data object ServerPreparing : LocalRoute

    /** 05 本机初始化失败。 */
    data object ServerFailed : LocalRoute

    /** 06 创建本机账户（07 是它的字段错误渲染）。 */
    data object AccountCreate : LocalRoute

    /** 08 初始化完成：没有按钮，自动进 09。 */
    data object ServerReady : LocalRoute

    /** 09 本机已停止。 */
    data object ServerStopped : LocalRoute

    /** 10 本机运行中。 */
    data object ServerLocal : LocalRoute

    /** 46 本机登录：16 的本机变体，第一行是「内置后端」。 */
    data object LocalLogin : LocalRoute

    /** 20 本机账户列表。 */
    data object ServerAccounts : LocalRoute

    /** 21 添加本机账户。 */
    data object ServerAccountsAdd : LocalRoute

    /** 22 本机备份列表。 */
    data object ServerBackups : LocalRoute

    /** 23 备份详情。 */
    data object BackupDetail : LocalRoute

    /** 24 恢复确认弹窗。 */
    data object BackupRestoreConfirm : LocalRoute

    /** 25 删除确认弹窗。 */
    data object BackupDeleteConfirm : LocalRoute

    /** 26 主机参数。 */
    data object ServerHost : LocalRoute

    // ---------- 14、16、18、19、44、45：远程 ----------

    /** 44 探活成功：显示的是**刚测通的那台**，所以地址必填。 */
    data class HealthzOk(override val origin: String) : RemoteRoute

    /** 16 登录：17 是它的错误渲染。 */
    data class RemoteLogin(override val origin: String) : RemoteRoute

    /** 18 远程已连接。 */
    data class RemoteDetail(override val origin: String) : RemoteRoute

    /** 19 远程断开：只由用户点「断开」产生。 */
    data class RemoteOffline(override val origin: String) : RemoteRoute

    /** 45 连接失败：所有「请求失败」的落点。 */
    data class RemoteFailed(override val origin: String) : RemoteRoute

    // ---------- 01–47 里的通用屏：本机与远程共用，因此自己带着 [Server] ----------

    /** 11 聊天空态：冷启动的落点。 */
    data class ChatWelcome(override val server: Server) : Route

    /** 37 聊天有消息。 */
    data class ChatMain(override val server: Server) : Route

    /** 12 会话抽屉。 */
    data class ChatDrawer(override val server: Server) : Route

    /** 13 设置。 */
    data class Settings(override val server: Server) : Route

    /** 27 账号管理（当前登录账户）。 */
    data class AccountManage(override val server: Server) : Route

    /** 28 改用户名。 */
    data class AccountUsername(override val server: Server) : Route

    /** 29 改密码。 */
    data class AccountPassword(override val server: Server) : Route

    /** 30 数据管理。 */
    data class DataManage(override val server: Server) : Route

    /** 31 API Key。 */
    data class DataApiKey(override val server: Server) : Route

    /** 32 删除所有对话的确认弹窗。 */
    data class DataDeleteConfirm(override val server: Server) : Route

    /** 33 导入历史的确认弹窗。 */
    data class DataImportConfirm(override val server: Server) : Route

    /** 34 字体大小。 */
    data class FontSize(override val server: Server) : Route

    /** 35 外观单选弹窗。 */
    data class AppearanceDialog(override val server: Server) : Route

    /** 36 语言单选弹窗。 */
    data class LanguageDialog(override val server: Server) : Route

    /**
     * 38 长按菜单：盖在 37 上的一层，所以要记住「按住的是哪条消息」。
     *
     * 载荷放路由而不是 `UiState`：它和屏是一一对应的，换屏之后还留着上一条的选择
     * 就是「菜单已经关了、点按钮却改了另一条消息」的来源。
     */
    data class ChatMenu(override val server: Server, val messageId: String) : Route

    /** 39 文本选中态：整条消息进选中态，所以只带消息 id（局部选区 v1 不做）。 */
    data class ChatSelect(override val server: Server, val messageId: String) : Route

    /** 40 按住说话。 */
    data class ChatHold(override val server: Server) : Route

    /** 41 上滑取消。 */
    data class ChatHoldCancel(override val server: Server) : Route

    /**
     * 42 来源卡：底部抽屉，记住是哪条回复的来源表。
     *
     * [sourceIndex] 为 null 是「全部网页」总览（正文下方「N 个网页」那条入口）；
     * 非 null 是从正文角标点进来的单条视图：同一张卡、同一套 UI，只留被点的那一条。
     * 载荷放路由（与 38/39 同一个判据）：界面不再另存「点了哪个角标」。
     */
    data class SourceCard(
        override val server: Server,
        val messageId: String,
        val sourceIndex: Int? = null,
    ) : Route

    /**
     * 43 站内浏览：地址与标题都是这一屏的构造参数。
     *
     * 不靠「再去会话里找一遍」拿地址——WebView 只认 URL，标题只是顶栏文案，
     * 两者在打开的那一下就已经确定；这样从 42 点进来也不会因为来源表刷新而换页。
     */
    data class ChatBrowse(override val server: Server, val url: String, val title: String) : Route

    /** 47 退出登录确认弹窗。 */
    data class LogoutConfirm(override val server: Server) : Route

    /** 开源许可：纯文本页，没有画稿，但它是页面不是弹窗。 */
    data class License(override val server: Server) : Route
}

/**
 * 日志与临时脚手架用的短名。
 *
 * 刻意不写成稿子编号（「09」那种）：编号只在 `docs/android-product.md` 的表里稳定，
 * 代码里改名时它就该跟着变，写死编号反而要求两处同时维护。
 */
fun Route.label(): String = when (this) {
    Route.Launch -> "① 启动"
    is Route.Picker -> "② 选择服务器"
    Route.ServerUninit -> "③ 未初始化"
    Route.ServerPreparing -> "④ 正在初始化"
    Route.ServerFailed -> "⑤ 初始化失败"
    Route.AccountCreate -> "⑥ 创建账户"
    Route.ServerReady -> "⑧ 准备完成"
    Route.ServerStopped -> "⑨ 服务已停止"
    Route.ServerLocal -> "⑩ 服务运行中"
    is Route.ChatWelcome -> "⑪ 聊天空态"
    is Route.ChatDrawer -> "⑫ 会话抽屉"
    is Route.Settings -> "⑬ 设置"
    Route.Healthz -> "⑭ 测试连接"
    is Route.HealthzOk -> "㊹ 测试成功"
    is Route.RemoteLogin -> "⑯ 远程登录"
    is Route.RemoteDetail -> "⑱ 远程已连接"
    is Route.RemoteOffline -> "⑲ 远程已断开"
    Route.ServerAccounts -> "⑳ 本机账户"
    Route.ServerAccountsAdd -> "㉑ 添加账户"
    Route.ServerBackups -> "㉒ 备份"
    Route.BackupDetail -> "㉓ 备份详情"
    Route.BackupRestoreConfirm -> "㉔ 恢复确认"
    Route.BackupDeleteConfirm -> "㉕ 删除确认"
    Route.ServerHost -> "㉖ 主机参数"
    is Route.AccountManage -> "㉗ 账号管理"
    is Route.AccountUsername -> "㉘ 改用户名"
    is Route.AccountPassword -> "㉙ 改密码"
    is Route.DataManage -> "㉚ 数据管理"
    is Route.DataApiKey -> "㉛ API Key"
    is Route.DataDeleteConfirm -> "㉜ 删除确认"
    is Route.DataImportConfirm -> "㉝ 导入确认"
    is Route.FontSize -> "㉞ 字体大小"
    is Route.AppearanceDialog -> "㉟ 外观"
    is Route.LanguageDialog -> "㊱ 语言"
    is Route.ChatMain -> "㊲ 聊天"
    is Route.ChatMenu -> "㊳ 长按菜单"
    is Route.ChatSelect -> "㊴ 文本选中"
    is Route.ChatHold -> "㊵ 按住说话"
    is Route.ChatHoldCancel -> "㊶ 上滑取消"
    is Route.SourceCard -> "㊷ 来源卡"
    is Route.ChatBrowse -> "㊸ 站内浏览"
    is Route.RemoteFailed -> "㊺ 远程连接失败"
    Route.LocalLogin -> "㊻ 本机登录"
    is Route.LogoutConfirm -> "㊼ 退出登录确认"
    is Route.License -> "开源许可"
}
