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
 */
sealed interface Route {
    /** 01 首次启动：只在这台机器还没有任何可用服务器时出现。 */
    data object Launch : Route

    /** 02 切换或添加服务器。首次进来只有「连接本机 / 连接远程」，日常有「当前」徽章。 */
    data object Picker : Route

    /** 03 本机未初始化。 */
    data object ServerUninit : Route

    /** 04 本机准备中：三步条的前两步。 */
    data object ServerPreparing : Route

    /** 05 本机初始化失败。 */
    data object ServerFailed : Route

    /** 06 创建本机账户（07 是它的字段错误渲染）。 */
    data object AccountCreate : Route

    /** 08 初始化完成：没有按钮，自动进 09。 */
    data object ServerReady : Route

    /** 09 本机已停止。 */
    data object ServerStopped : Route

    /** 10 本机运行中。 */
    data object ServerLocal : Route

    /** 11 聊天空态：冷启动的落点。 */
    data object ChatWelcome : Route

    /** 12 会话抽屉。 */
    data object ChatDrawer : Route

    /** 13 设置。 */
    data object Settings : Route

    /** 14 远程探活（填地址 + 测试连接）。15 是它的错误渲染。 */
    data object Healthz : Route

    /** 16 登录：远程用域名，本机用「内置后端」。17 是它的错误渲染。 */
    data object RemoteLogin : Route

    /** 18 远程已连接。 */
    data object RemoteDetail : Route

    /** 19 远程断开：只由用户点「断开」产生。 */
    data object RemoteOffline : Route

    /** 20 本机账户列表。 */
    data object ServerAccounts : Route

    /** 21 添加本机账户。 */
    data object ServerAccountsAdd : Route

    /** 22 本机备份列表。 */
    data object ServerBackups : Route

    /** 23 备份详情。 */
    data object BackupDetail : Route

    /** 24 恢复确认弹窗。 */
    data object BackupRestoreConfirm : Route

    /** 25 删除确认弹窗。 */
    data object BackupDeleteConfirm : Route

    /** 26 主机参数。 */
    data object ServerHost : Route

    /** 27 账号管理（当前登录账户）。 */
    data object AccountManage : Route

    /** 28 改用户名。 */
    data object AccountUsername : Route

    /** 29 改密码。 */
    data object AccountPassword : Route

    /** 30 数据管理。 */
    data object DataManage : Route

    /** 31 API Key。 */
    data object DataApiKey : Route

    /** 32 删除所有对话的确认弹窗。 */
    data object DataDeleteConfirm : Route

    /** 33 导入历史的确认弹窗。 */
    data object DataImportConfirm : Route

    /** 34 字体大小。 */
    data object FontSize : Route

    /** 35 外观单选弹窗。 */
    data object AppearanceDialog : Route

    /** 36 语言单选弹窗。 */
    data object LanguageDialog : Route

    /** 37 聊天有消息。 */
    data object ChatMain : Route

    /** 38 长按菜单。 */
    data object ChatMenu : Route

    /** 39 文本选中态。 */
    data object ChatSelect : Route

    /** 40 按住说话。 */
    data object ChatHold : Route

    /** 41 上滑取消。 */
    data object ChatHoldCancel : Route

    /** 42 来源卡。 */
    data object SourceCard : Route

    /** 43 站内浏览。 */
    data object ChatBrowse : Route

    /** 44 探活成功。 */
    data object HealthzOk : Route

    /** 45 连接失败：所有「请求失败」的落点。 */
    data object RemoteFailed : Route

    /** 46 本机登录：16 的本机变体，第一行是「内置后端」。 */
    data object LocalLogin : Route

    /** 47 退出登录确认弹窗。 */
    data object LogoutConfirm : Route

    /** 开源许可：纯文本页，没有画稿，但它是页面不是弹窗。 */
    data object License : Route
}
