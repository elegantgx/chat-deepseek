# Android 产品形态

> 本文钉死 Android 端的产品形态、通道分工与工程形态；渲染细则见 `docs/android-render.md`，
> 视觉复刻见 `docs/android-visual.md`，静态界面示意在 `docs/android/mockups/`。
> 当前状态：连接层、数据层、正文渲染与 45 个路由界面均已落地，i18n 已接；视觉换装已按稿做完四组，
> 整体仍待真机逐屏验收。

## 1. 一句话

Android 是 chat-deepseek 的移动客户端，**原生 Kotlin + Jetpack Compose**：主界面是聊天
（对标 DeepSeek 官方 App）；**服务器可选**（本机或远程自建）；业务数据一律走 HTTP `/api/v1`，
本机另有一条 **ipc 控制面**；**远程服务器只登录 + 聊天，App 不代管**。

## 2. 服务器模型

| 服务器 | 是什么 | 数据面 | 控制面 |
| --- | --- | --- | --- |
| 本机 | APK 内置的同一份 Go 后端，在本机启动，只监听 `127.0.0.1` | HTTP `/api/v1`（回环） | **ipc**：启停、账户、备份、配置、登录态 |
| 远程 | 用户自建的 chat-deepseek 服务端（`https://…`） | HTTP `/api/v1`（网络） | **没有**：运维由用户自己在服务器上做 |

- **本机服务不能当服务端**：只为当前设备服务，不能给浏览器或其它设备访问。
- **数据面统一 HTTP**：连本机也是 `http://127.0.0.1:<port>`，不因为「本机」发明另一套业务协议。
- **远程只允许 https**；明文只允许 `127.0.0.1` / `localhost`。证书错误不绕过、没有「忽略证书」开关。
- **Android 不代管远程服务器**：不封装 SSH、不做远程运维面板、不摆置灰的假按钮。

## 3. 服务器与账号

```text
ServerProfile 1 ── n Account ── 1 Credential
  LOCAL（唯一、内置、不可删）   id / profileId / username      加密后的 cookie
  REMOTE（可增删，存 origin）   displayName / lastUsedAt        AAD = profileId + accountId
```

- **LOCAL 不存 origin**：端口由 ipc 在运行时决定，存进档案只会过期。
- **多账号是必须项**，本机与远程同一套模型。本机账号由后端（ipc `account.*`）创建管理，App 只负责登录；
  远程只能「已登录的账号列表 + 添加账号（登录）」，不能创建/改密。
- **每个账号一套独立 CookieJar 与独立 CSRF**。cookie 不区分端口，共用一套必然串味。
- **切换服务器或账号 = 硬重置**：中止进行中的流式、清空内存数据、重建连接；不做跨档案缓存。
- **过期语义**：401 → 标记 `expired`、清 cookie、保留用户名，提示重新登录。不删账号、不静默降级、不用别的账号顶替。
- **密码不落盘**，只留 cookie。切换已登录账号不再要求密码，直到会话过期。
- **离线不做缓存**：连不上就明确显示连不上，不给过期内容。

## 4. 通道分工

| 通道 | 负责 | 不负责 |
| --- | --- | --- |
| ipc（stdio NDJSON） | 本机服务启停/日志、初始化与登录态、账户管理、备份、主机参数 | 任何聊天业务数据 |
| HTTP `/api/v1` | 会话与消息、流式回复、附件、语音、设置、账号登录 | 本机服务管理 |
| HTTP `/healthz` | 远程探活（免登录） | — |

## 5. 认证与首次使用

本机是**双通道双登录态**，两侧 token 不通用（`ScopeWeb` 与 `ScopeCLI` 互不冒用）：

| 通道 | 用途 | 有效期 |
| --- | --- | --- |
| HTTP cookie（`ScopeWeb`） | 聊天数据面 | 30 天 |
| ipc 会话（`ScopeCLI`） | 本机管理面 | 12 小时滑动 |

- 登录页只问一次密码，背后同时做 HTTP 登录与 ipc 登录。
- **Android 上 ipc 会话文件固定为 `ipc.json`**（不带 PID）：桌面端「每进程一份」是为了多实例隔离，
  Android 只有一个 ipc 进程且已排除双开。App 启动时调一次 `auth.whoami` 滑动续期。
- 首次使用：`auth.whoami.initialized` 判断是否需要初始化 → 需要就 `auth.setup` 建 Owner → 再走 HTTP 登录。**不靠猜数据库文件是否存在。**
- 顺序是硬的：**没有活动 Owner 时 `serve` 拒绝启动**，所以建 Owner 必须排在任何 `service.start` 之前；全新安装的数据目录是空的，App 若不自带初始化入口，会出现「服务点了没反应」的假故障。
- 远程：填 https 地址 → `GET /healthz` 探活 → 登录。失败要区分「地址错 / 证书错 / 不兼容 / 不可达」。
- 登录响应 `sessionResponse` 没有 `hasApiKey`（只有 `/auth/me` 的 `meResponse` 带），所以登录成功后会再打一次 `/auth/me`：既拿准确状态，也证明 cookie 进了 CookieJar。

## 6. 本机服务生命周期

- **不做前台服务**：服务生命周期 = App 进程生命周期。App 被杀，本机服务随之结束，正在生成的回复中断并显式标注；远程连接不受影响。
- **端口自动选**（`127.0.0.1:0`）：ipc 从 serve 的启动输出取实际地址，`system.status` 报实际值，App 每次在运行时读取，不落盘。**默认配置是固定端口 `127.0.0.1:8090`**，所以每次拉起 ipc 都要把 `listen` 钉成 `127.0.0.1:0`（一次空转 RPC，已移进 `LocalServer.connect()`）——漏了，全新安装就会悄悄跑在 8090 上。
- **不盲目 spawn**：先 `system.status`，在跑就复用，否则启动。两个 serve 指向同一数据目录会锁库。
- **版本不一致自动重启服务**（App 升级后残留的旧二进制不允许继续跑）。
- **子进程管道必须容错**：ipc 进程死掉后读 stdout/stderr 会立刻 EOF 或抛 `IOException`，而 Android 上**任何线程**的未捕获异常都会杀掉整个 App；所以读写线程一律就地吞掉异常，转入「连接已断开」状态，由上层决定重连或重建。
- **ipc 每次 RPC 上限 30s**：超时即判定进程失联并换一个新 ipc。这不是性能优化而是正确性——`call` 是串行阻塞读，一次不回话会卡死后续所有调用（真机表现是整屏无响应）。
- 服务日志页待定（ipc 的 `service.logs` 能力现成）。

## 7. 已实测（本机与远程）

真机（arm64）上「APK 内的 Go 后端 ↔ Kotlin 壳」与「Kotlin 壳 ↔ 远程 HTTPS 服务端」两条链路已跑通，以下为实测结论而非设计推断：

- 二进制从 `jniLibs/arm64-v8a/libchatd.so` 释放到 `nativeLibraryDir` 后可 `exec`；LOAD 段 16KB 对齐；驻留时 `ps` 可见 App → ipc → serve 两层子进程，`am force-stop` 后全部消失。
- ipc 握手 `system.capabilities` 返回 `ipcVersion=1`、`platform=android`、22 个方法；`auth.setup` / `auth.login` 通过，滑动续期有效；SIGKILL ipc 后重拉、正常关 ipc（stdin EOF）后冷启动，登录态都保留（`sessions/ipc.json` 权限 0600）。
- `service.start` 拉起 `serve` 并绑定回环端口，`/healthz` 200，`service.stop` 干净退出；动态端口实测 35417/36251，同机浏览器直连该端口返回页面；Activity 反复重建 5 次 `onCreate` 只 spawn 1 次 ipc。
- 数据面与版本锁：`POST /auth/login` 拿 Cookie + CSRF，`GET /auth/me` 仅凭 Cookie 换回身份，不带 `X-CSRF-Token` 的写请求 403 `invalid_csrf`；建会话后整包重读与提交的 JSON 完全一致（含未建模字段），旧版本 PUT 拿到 409，删除 204、再读 404；消息模型整包往返不丢未知键，Web 端真实会话（含分支）读回零改动。
- 流式：首事件约 190–400ms，事件序列完整（中途夹 `ping`），正文与 `stop_reason` 正确；`stream/` 解析后 `applyEvent` 归并、`settleReply` 收尾落盘，`toRequestMessages` 与实发请求逐键相等。
- 发送与派生动作：三轮真实发送（`end_turn`、深度思考块、停止）落盘一致；重新生成/编辑提问/切版本/续写都在远程账号上真跑过，Web 端看到的版本号与数据一致。
- 附件上传下载逐字节一致、`serverId` 写回、`imageSizeChecked=true`；历史「导出 → 清空 → 导入」往返通过，Web 端与 Android 归档可互读；跨客户端写入互通。
- Keystore AES-GCM：同明文两次密文不同（IV 随机），换 AAD 或改动密文一位都抛 `AEADBadTagException`；数据面登录态跨进程可用，serve 端口变化后 cookie 仍有效。
- 远程 HTTPS：tailnet 域名证书被系统信任、HTTP/2、TLS 1.3，登录/设置/写 Key/verify/流式/会话全通；同一域名明文请求被网络安全策略拦截（`CLEARTEXT … not permitted`）。`latest_reminder` 的平台槽必须写 `App`（写 `Android` 上游 400）。

远程实测环境是用户自建服务端 + tailnet 域名证书；公网 VPS、自签证书、反向代理前缀未验证。

## 8. 界面结构

- **主界面是聊天**：顶栏、消息流、药丸输入区、底部 AI 生成提示；会话历史走抽屉；不设管理类底部 tab。**设置**第一组是「服务器」：显示当前连接，可切换、添加远程；选中本机时挂服务状态/启停/监听/版本/数据目录、本机账户、备份，选中远程时只有地址、状态、登录账户。
- 静态示意共 47 张屏 + 37 的 13 张中间态稿（`docs/android/mockups/screens/`）；怎么看、怎么截，见 `docs/android/mockups/README.md`。
- 聊天这一组（11/12 + 37–43）：
  - **37 有消息**：思考折叠条（收起）、正文、来源条（3 圆标 +「N 个网页」）、底部两行（左复制/朗读、右重新生成；第二行分支 `n / n`）、输入卡。输入卡右侧只有两个按钮：**「+」**（点开输入卡下方的拍照/相册/文件三入口）与**发送/停止**；语音不占按钮——输入为空时长按输入框即「按住说话」（placeholder「发消息或按住说话」）。
  - **待发附件在输入框边框内部、文字上方**，与消息附件同一套卡形小一号（图片 72×64、文件卡 178×64），右上角灰色实心圆 ×；上传中半透明遮罩 + 转圈，失败红边 + 红字可重试。
  - **已发送附件**：图片与文件卡全部排在气泡上方一行、等高、整行贴右（图片 60×54，点开全屏大图：黑底、等比、右上「关闭」、双指缩放 1–5x/拖动/双击回 1x；文件卡 150×54，图标块 + 文件名/大小，不可点击、没有 ×）。聊天页**右滑**进 12 会话抽屉，抽屉内横滑回聊天页。
  - 正文左右留白 24dp、用户气泡贴右 16dp，气泡左半圆/右圆角方形/右下角最小；顶栏 66dp、标题左对齐。
  - **38 长按菜单**：复制、选择文本、重新生成、朗读；无遮罩，浮卡分层；不做赞踩、分享、更多。**39 文本选中**：底部升起的抽屉（遮罩 + 标题「选择文本」+ 右上 ✕，占屏约 64%），内容是这条回复的**纯文本**、可滚动、整段可选中（系统选区 + 系统浮条复制），不给「复制整条」按钮。
  - **40/41 按住说话**：底部升起渐变（录音蓝 / 取消红），提示语 + 波形刻度；按住期间输入卡隐藏。**42 来源卡**：底部抽屉，标题「搜索结果」+ 关闭，来源带序号角标，条目不设选中态。**43 站内浏览**：只有 App 顶栏（关闭 / 网页标题 / 外部浏览器），内容就是网页本身。
- **37 的 13 张中间态稿不是新路由**：`chat-main-thinking`（思考中限行窗口）、`chat-main-thinking-open`（全文）、`chat-main-streaming`（流式中）、`chat-main-files`（附件）、`chat-main-stopped`（已停止）、`chat-main-reply-failed`（失败）、`chat-main-attach`（三入口瓷砖）、`chat-main-image-viewer`、`chat-main-reveal`、`chat-main-autoread`、`chat-main-images-single|double|triple`；结构以稿为准，视觉判据见 `docs/android-render.md` §5.2。
- **附件的位置/尺寸/卡形以 `docs/android/mockups/` 为准**（已按稿实现：`AttachmentRows.kt`/`AttachmentImages.kt`）。其余视觉（配色/字体/间距、手抄图标、气泡形状、输入卡外形、思考顶边渐隐/双箭头、等待三点、来源条圆标等）按「设计底座 → 45 屏一次换装」推进，不逐屏混装；稿件与实现冲突时以稿为准。

### 8.1 每屏出口（跳转的事实源）

界面跳转以 `docs/android/mockups/screens/` 的 47 张稿子为准。下表**只写出口**：这一屏上每个能换屏的交互 → 目标屏。
入口写成列表最容易错，出口是可枚举的，全表扫一遍就能查出孤儿页和指向不存在稿子的边。

- `07 / 15 / 17` **不是路由**，是同屏的错误渲染，不出现在任何箭头后面。
- 同屏开关（深度思考、智能搜索、静音）、输入框、纯本地状态不列；导出交给系统文件选择器，也不列。
- 四条不变量：不在本机状态就没有 `ipc` 和 `serve`（所以 02 上「非当前的本机」一定处于已停止，落 09 是真实状态）；鉴权一失败就推登录页（46 本机 / 16 远程），这是任何 `/api/v1` 401 的统一后果；冷启动自动拉起 `serve`，失败落 09 贴红字，不新开屏；**每屏都有返回**——`Back` 是全局边，不逐行写，交给 `ConnectionMachine.back()`：有来路就弹一层，栈空回 01，绝不原地不动。
- 换服务器是硬重置：旧会话关掉、来路栈整条清空（旧屏属于上一台）。漏掉的症状最迷惑：46 上写着「内置后端」、请求却打到远程，看着像密码错其实是串台。
- **「在哪台服务器上」是屏的属性，不是 `UiState` 的字段**：`Route` 分 `LocalRoute`（本机屏，没地方存地址）、`RemoteRoute`（远程屏，地址是必填构造参数）与通用屏（自带 `Server`），所以「本机屏带远程地址」「远程屏没有地址」在类型上写不出来。服务器只在三处变化（冷启动、02 的两个选择、登出），三处都清栈，`栈里不会混两台服务器` 由单测钉住；登录目标是命令参数（`Effect.Login(Server, …)`），执行器不现场读状态。
- **本机是先服务、后登录**：进入本机时先看 `serve` 在不在跑，停着落 09，启动成功后再决定 11 还是 46；登录动作不负责起服务。探测回报的是「数据面会话能不能用」（`IpcFacts.sessionReady`），不是 ipc 的 `auth.whoami`（那只是管理面登录态）。
- **冷启动回到「上次用过的那台」**：依据账号的 `lastUsedAt`，每次连上时推进，**不看还有没有 cookie**。登出只清当前服务器的凭据，下次启动仍回这台并要求登录；没有有效凭据落该服务器的登录页（本机 46 / 远程 16），只有「有凭据但服务端不认」才贴「登录已过期」。
- 已定取舍：08 停 2.5s（第三步对钩要看得见）再自动 → 09；09 启动成功 → 11；04 跑完前两步 → 06；24 恢复并重启 → 10；退出登录 → 01；开源许可页无稿，按许可证分组、点开读全文。

| 稿子 | 出口 |
| --- | --- |
| 01 `launch` | 「选择服务器」→ 02。 |
| 02 `server-picker` | 本机入口 → 03（未初始化）/ 09（已初始化、服务停着）/ 46（服务在跑、会话不能用）/ 11（服务在跑、磁盘会话能恢复）；远程卡或「连接远程」→ 14；返回 → 来处。落哪个由起 ipc 后的一次探测决定（顺带恢复本机会话）。**两个选择都是换服务器 = 硬重置：来路栈清空**。 |
| 03 `server-uninit` | 「初始化」→ 04；「切换或添加服务器」→ 02。 |
| 04 `server-preparing` | 前两步完成 → 06；失败 → 05。 |
| 05 `server-failed` | 「重试」→ 04；「切换或添加服务器」→ 02。 |
| 06 `account-create` | 「创建」成功 → 08；字段不合法 → 留本屏（按钮禁用，07 是那种样子）；被 ipc 拒 → 留本屏贴红字。 |
| 07 `account-create-error` | 06 的字段错误渲染：改到合法 → 06 的正常样子。 |
| 08 `server-ready` | 自动 → 09。 |
| 09 `server-stopped` | 「启动服务」→ 11（磁盘会话能恢复）或 46（起得来但无数据面会话）；启动失败 → 留本屏贴红字；本机账户 → 20；本机备份 → 22；主机参数 → 26；「切换或添加服务器」→ 02。 |
| 10 `server-local` | 「重启」→ 留本屏；重启后没有数据面登录态 → 46；「停止服务」→ 09；本机账户 → 20；本机备份 → 22；主机参数 → 26；「切换或添加服务器」→ 02。 |
| 11 `chat-welcome` | 右滑/抽屉 → 12；按住说话 → 40；「新建对话」→ 11（清空成空态）；消息落定 → 37；鉴权失败 → 46 / 16。 |
| 12 `chat-drawer` | 点会话 → 37；长按会话行或行尾 ⋯ → 会话操作（重命名 / 删除，无新屏；删掉当前会话 → 11）；搜索框点击 → 提示暂不支持；底部账户整卡 → 13；关闭 → 11 / 37。 |
| 13 `settings` | 服务器行 → 09 / 10（本机）或 18 / 19 / 45（远程）；账号管理 → 27；数据管理 → 30；语言 → 36；外观 → 35；字体大小 → 34；开源许可 → 许可页（无稿）；「退出登录」→ 47；返回 → 11 / 37。 |
| 14 `server-healthz` | 地址框原地改；「测试连接」成功 → 44；失败 → 15；返回 → 02。 |
| 15 `server-healthz-failed` | 14 的错误渲染：改地址再测 → 44（成功）/ 留本屏（再失败）；返回 → 02。 |
| 16 `server-remote-login` | 「登录并进入聊天」成功 → 11；凭据错 → 17；连不上 → 45；返回 → 来处（44 / 27）。 |
| 17 `server-remote-login-error` | 16 的错误渲染：重填再登录 → 16。本机登录出错也用它。 |
| 18 `server-remote-detail` | 「断开」→ 19；「切换或添加服务器」→ 02。 |
| 19 `server-remote-detail-offline` | 「连接」→ 18（会话还在）/ 16（会话没了）；探活失败 → 留在本屏贴字（清忙碌态，可再点）；「切换或添加服务器」→ 02。 |
| 20 `server-accounts` | 「添加账户」→ 21；返回 → 10 / 09。 |
| 21 `server-accounts-add` | 「创建」→ 20。 |
| 22 `server-backups` | 点某条 → 23；「新建备份」服务运行时禁用，停着时 → 留本屏出进度；返回 → 10 / 09。 |
| 23 `server-backup-detail` | 「恢复并重启」→ 24；「删除备份」→ 25；返回 → 22。 |
| 24 `server-backup-restore-confirm` | 「取消」→ 23；「恢复并重启」成功且有数据面会话 → 10；成功但会话没了 → 46（服务在跑）；失败且服务已停 → 09，留在 24 贴字则服务还在。 |
| 25 `server-backup-delete-confirm` | 「取消」→ 23；「删除」→ 22。 |
| 26 `server-host` | 「保存」→ 10 / 09；返回 → 10 / 09。 |
| 27 `account-manage` | 用户名 → 28；密码 → 29；「切换用户」→ 16（远程）/ 46（本机）；返回 → 13。 |
| 28 `account-username` | 「确认」→ 27。 |
| 29 `account-password` | 「确认」→ 27。 |
| 30 `data-manage` | API Key → 31；「导入历史对话」→ 33；「删除所有对话」→ 32；「导出」→ 系统文件选择器；返回 → 13。 |
| 31 `data-apikey` | 「确认」→ 30。 |
| 32 `data-delete-confirm` | 「取消」→ 30；「删除」→ 30（聊天回到 11 的空态）。 |
| 33 `data-import-confirm` | 「取消」→ 30；「导入」→ 30。 |
| 34 `font-size` | 返回 → 13。 |
| 35 `appearance-dialog` | 「确认」→ 13。 |
| 36 `language-dialog` | 「确认」→ 13。 |
| 37 `chat-main` | 右滑 → 12；长按消息 → 38；选中文本 → 39；按住说话 → 40；来源卡 → 42；站内浏览 → 43；抽屉 → 12；「开启新对话」（顶栏）→ 11；鉴权失败 → 46 / 16；连接断开 → 19 / 45。 |
| 38 `chat-menu` | 复制 / 重新生成 / 朗读 → 37；选择文本 → 39（用 swap 换屏，39 的返回落 37）。 |
| 39 `chat-select` | 关闭（✕）→ 37；复制走选中后的系统浮条，不换屏。 |
| 40 `chat-hold` | 松手发送 → 37；上滑 → 41。 |
| 41 `chat-hold-cancel` | 松手取消 → 37；滑回 → 40。 |
| 42 `chat-source` | 点来源 → 43；关闭 → 37。 |
| 43 `chat-browse` | 返回 → 42 / 37。 |
| 44 `server-healthz-ok` | 「登录」→ 16；返回 → 14。 |
| 45 `server-remote-detail-failed` | 「重连」→ 用档案里已存的 cookie 恢复会话：成功 → 11（不重输地址/密码）；凭据失效/没有凭据 → 16；网络仍失败 → 留本屏贴字可再点。恢复对网络错误自动重试 2 次，整次调用 8s `callTimeout`（含 DNS）。「切换或添加服务器」→ 02。 |
| 46 `server-local-login` | 只在服务已启动时出现（09 启动成功但没会话 / 冷启动恢复失败 / 401 回推 / 27 切换用户）；「登录并进入聊天」成功 → 11；凭据错 → 17；返回 → 来处（02 / 27 / 11）。登录本身不启动服务；一次密码同时建立 **ipc 管理面**与 **HTTP 数据面**，普通 `User` 登不上管理面时只跳过管理面、不挡聊天。 |
| 47 `logout-confirm` | 「取消」→ 13；「退出登录」→ 01（只删凭据，账户/会话/附件都不动）。 |

### 8.2 冷启动（不从任何屏幕点出来的那一条）

01 既是「首次启动」，也是「还不知道该画哪一屏」的瞬间。进程起来后先什么都不画（走系统启动图，
`Busy.Bootstrapping`），等执行器把「这台设备上有什么」查清楚再落屏。`firstUse` 只表示**这台设备上
还从没有过本机数据**，不表示有没有登录；所以登出回 01 时它是 `false`。

| 查到的事实 | 落点 | `firstUse` |
| --- | --- | --- |
| 档案是空的 | 01 | `true` |
| 有档案但一条账号都没有（文件损坏等） | 01 | `false` |
| 数据目录被清过，本机要重新初始化 | 03 | `true` |
| 最近用过的那台**没有有效凭据**（刚登出 / 从没登录） | 本机 46、远程 16，不贴字 | `false` |
| 最近用过的那台**有凭据但服务端不认**（401 / 过期） | 46 / 16，贴「登录已过期」 | `false` |
| 会话恢复成功 | 11 | `false` |
| 本机服务拉不起来（有凭据、初始化过） | 09 贴红字 | `false` |
| ipc 起不来 | 05 | `false` |
| 远程连不上（网络，不是 401） | 45（恢复内部对网络错误自动重试 3 次，避免冷启动瞬间的连接超时直接判失败） | `false` |

三点别读错：**选哪台看 `lastUsedAt`，不看还有没有 cookie**；**本机这条路里 `serve` 是 `bootLocal`
先拉起来的**（所以「本机没凭据」落 46 而不是 09，46 后面确实有服务在跑）；**远程恢复失败不冒充
本机失败**（按候选的服务器类型翻成事实：远程 → 45，异常进日志，不画成 05）。

映射在 `data/connection/ConnectionMachine.kt` 的 `Route.Launch` 分支里，执行器只回报事实（`BootOutcome`），
不自己决定跳哪，这样换一套界面不用碰执行器。

## 9. 工程形态

- **原生 Compose**，不复用 Web UI。WebView 只在渲染 Mermaid 与 43 站内浏览时使用。
- **单模块 `:app` + 包分层**（`ipc/`、`data/`、`render/`、`ui/`），不提前拆多模块；原生 Compose 不复用 Web UI，WebView 只在渲染 Mermaid 与 43 站内浏览时使用。
- **version catalog**（`android/gradle/libs.versions.toml`）+ **Hilt（KSP）**：AGP 8.7.3 / Kotlin 2.0.21 / KSP 2.0.21-1.0.27 / Hilt 2.52 / OkHttp 4.12.0 / kotlinx-serialization 1.7.3 / 协程 1.9.0 / activity 1.9.3 / Compose BOM 2024.12.01（实际生效 Compose UI/Foundation/Runtime 1.8.2、Material3 1.3.2，由 HaliLib alpha03 的传递依赖抬升）/ navigation 2.8.5 / hilt-navigation 1.2.0。Compose 编译器是 Kotlin 2.0 起的独立插件（**不写** `composeOptions.kotlinCompilerExtensionVersion`）；界面基类是 `ComponentActivity`（Hilt 2.52 明确拒绝裸 `Activity`），单 Activity + `setContent`。
- **进程级单例**（`di/AppModule.kt`）：`LocalServer`（ipc 持有者）、`ConnectionController`（状态机执行器）、`ChatRuntime`（连接 + 状态层 + 设置快照，实现 `ConnectionPort`）、`OkHttpClient`、`@DataDir File`、`@NativeBinary File`，另有 `ProfileStore` 与 `SecretBox`。界面只注入不构造（小窗反复进出实测触发 5 次 `onCreate`，手工 new 的单例会跟着重建）。`ChatRuntime` 必须放进程级：它装着正在流的回复、在途上传与草稿，挂到 ViewModel 上则「按返回把聊天目标弹出」会掐断流；它不持有 Context/Activity，也不存界面状态。
- 执行器单锁串行、单命令 120s 上限、冷启动幂等、日志脱敏（密码不进日志）。
- **`data/`**：`profile/`（档案与账号落盘，临时文件 + fsync + rename）、`crypto/`（Keystore AES-GCM，AAD 绑定账号）、`auth/`（cookie 加密落盘、登录态恢复、每账号一套 CookieJar）、`net/`（ServerTarget 决议、ApiClient、CSRF 失效自动重取）、`stream/`（SSE 分帧、事件映射、流式客户端与失败分类）、`chat/`（会话 CRUD、内存版本簿与串行保存，会话本体按原样 JSON 搬运）、`model/`（消息/块/附件/引用/用量类型化视图，持有原始 JSON、未知键不丢；分支算法照搬 `branches.ts`）、`reply/`（事件归并、收尾与续写资格、请求上下文、生成请求体与系统信息快照，照搬 `reply.ts`）、`files/`（原件存储、multipart 上传、purpose 表）、`history/`（归档 v3：ZIP 读写校验、schema、归档↔本地转换、暂存换 ID、导入导出清空）、`state/`（列表/打开/改名/删除、发送与流式、停止、自动标题、重新生成/编辑/切版本/续写、附件补传与失效重传、草稿、保存串行与删除期间不写回）、`settings/`（偏好白名单、Key 增删校验与 verify 错误归类）、`speech/`（AudioRecord + WAV）。
- **i18n**：`tools/gen-android-strings.mjs` 从 `src/i18n/zh.ts`、`en.ts` 生成 `values/strings_web.xml` 与 `values-zh/strings_web.xml`（key 转 snake_case、`{name}` 占位符保留、`formatted="false"`；zh/en 不一致或与手写资源重名则构建失败），挂在 `preBuild`；Android 独有文案手写在 `values/strings_android.xml`（`android_` 前缀，en/zh 一一对应）。Kotlin 用 `tr(...)` / `Context.tr(...)`；数据层用户可见文案用 `UiText`（`Res` 或服务端原文 `Raw`）。`LocaleStore` 缓存 `zh-CN`/`en-US`，`attachBaseContext` 包 `Configuration`，`MainActivity` 观察 `preferences.locale` 不一致时写缓存再 `recreate()`；`null` = 跟随系统。日志、内部断言、协议字段、发往模型的提示词保持中文并列入白名单。生成文件是构建产物。
- **版本号**：`versionName` 取自 `package.json`，`versionCode = (major*10000 + minor*100 + patch)*100 + officialPatch`（`0.1.5-official0.1.4` → `10504`）；tag 必须等于 `v<version>`。
- **签名与 CI**：release 只从环境变量读 keystore；CI 是 `.github/workflows/release-android.yml`（`environment: Releases`，密钥名见 `docs/operations.md` §4）。本地缺变量时出 unsigned 包，CI 用 `apksigner` 兜底。JDK 21、Android SDK 35、NDK 27.2.12479018、Gradle 8.10.2，只出 arm64 APK。
- **R8 / 构建 / 测试**：release 开 minify + shrink，keep 规则只在 `android/app/proguard-rules.pro`（WebView JS 桥、JLaTeXMath 反射点），`mapping.txt` 作为 CI artifact 供 retrace；`internal/webui` 在 `GOOS=android` 下 `Available=false`，`libchatd.so` 比带 Web UI 小约 4.3MB，Android 构建不需要 `pnpm build`；JVM 单测跑纯逻辑（解析、WAV、序列化、状态机、执行器 fake），界面靠真机手测，不做 instrumented test，渲染 golden 语料暂缓（理由见渲染文档）。
- **日志只进 logcat、不落文件**：不引入统计或崩溃上报 SDK；意料之外的异常 `Log.w` 留一条，用户可见错误走 `UiText`；App 只连用户指定的服务器与回环地址。包名 `com.elegantgx.deepseek`；minSdk 26，targetSdk 35，仅 `arm64-v8a`；锁竖屏。

## 10. 明确不做

- WebView 承载聊天主界面（历史方案，已废弃）。
- 离线缓存与本地数据库镜像。
- 赞/踩（服务端无反馈接口）；分享（将来形态：生图 + 独立页面）。
- 前台服务与后台保活。
- 崩溃上报、埋点、遥测。
- 远程运维 / SSH / 远程终端。
- 复制任何官方 App 的代码或资源；字体、JS bundle 一律取上游开源来源。

## 11. 待定

已定（曾有歧义、现已拍板）：语音是长按说话、上滑取消（不做点按切换，入口是空输入时长按输入框）；
附件入口统一收进一个「+」；文本选择是底部抽屉里整条纯文本可选（不做局部字符级选区）；来源卡是底部抽屉、
条目无选中态；站内浏览只有 App 顶栏；本机服务跟着「服务器选择」启动、切远程由 `Effect.CloseLocal`
停掉（停 serve → 关 ipc → 关连接）；视觉阶段按 `docs/android/mockups/` 逐屏做。

仍待定：分享的最终形态；像素级细节（间距、字号、暗色取值）以稿件为起点，实现时按真机再调。

## 12. 未做与已知缺口

### 12.3 功能缺口（编号沿用旧文档，Android 代码注释引用此节）

- 未做：流式淡入、语音波形/音量（需要 `AudioRecord` 采集幅度）、服务日志页（产品未定）、升级迁移（P1.5 之前的旧档案不兼容）。
- 已接：删会话清理本地原件、顶栏静音 = 全局自动朗诵开关（手动朗读是一次性的、不改开关）、引用角标可点（A′，只显示单条来源）。
