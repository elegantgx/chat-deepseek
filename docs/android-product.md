# Android 产品形态

> 本文钉死 Android 端的产品形态、通道分工与工程形态。
> 渲染细则见 `docs/android-render.md`；静态界面示意在 `docs/android/mockups/screens/`。
> 当前状态：**架构已定，未实现**。

## 1. 一句话

Android 是 chat-deepseek 的移动客户端，**原生 Kotlin + Jetpack Compose**：主界面是聊天
（对标 DeepSeek 官方 App）；**服务器可选**（本机或远程自建）；业务数据一律走 HTTP `/api/v1`，
本机另有一条 **ipc 控制面**；**远程服务器只登录 + 聊天，App 不代管**。

## 2. 服务器模型

| 服务器 | 是什么 | 数据面 | 控制面 |
| --- | --- | --- | --- |
| 本机 | APK 内置的同一份 Go 后端，在本机启动，只监听 `127.0.0.1` | HTTP `/api/v1`（回环） | **ipc**：启停、账户、备份、配置、登录态 |
| 远程 | 用户自建的 chat-deepseek 服务端（`https://…`） | HTTP `/api/v1`（网络） | **没有**：运维由用户自己在服务器上做 |

关键约束：

- **本机服务不能当服务端**。只为当前设备服务，不能给浏览器或其它设备访问。
- **数据面统一 HTTP**：连本机也是 `http://127.0.0.1:<port>`，不因为「本机」发明另一套业务协议。
- **远程只允许 https**；明文只允许 `127.0.0.1` / `localhost`。证书错误不绕过、没有「忽略证书」开关。
- **Android 不代管远程服务器**。不封装 SSH、不做远程运维面板、不摆置灰的假按钮。

## 3. 服务器与账号

```text
ServerProfile 1 ── n Account ── 1 Credential
  LOCAL（唯一、内置、不可删）   id / profileId / username      加密后的 cookie
  REMOTE（可增删，存 origin）   displayName / lastUsedAt        AAD = profileId + accountId
```

- **LOCAL 不存 origin**：端口由 ipc 在运行时决定，存进档案只会过期。
- **多账号是必须项**，本机与远程同一套模型。本机账号由后端（ipc `account.*`）创建管理，
  App 只负责登录；远程只能「已登录的账号列表 + 添加账号（登录）」，不能创建/改密。
- **每个账号一套独立 CookieJar 与独立 CSRF**。cookie 不区分端口，共用一套必然串味。
- **切换服务器或账号 = 硬重置**：中止进行中的流式、清空内存数据、重建连接；不做跨档案缓存。
- **过期语义**：401 → 标记 `expired`、清 cookie、保留用户名，提示重新登录。
  不删账号、不静默降级、不用别的账号顶替。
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
- **Android 上 ipc 会话文件固定为 `ipc.json`**（不带 PID）：桌面端「每个进程一份」是为了多实例隔离，
  而 Android 只有一个 ipc 进程且已排除双开。App 启动时调一次 `auth.whoami` 滑动续期，
  只要 12 小时内开过 App，管理面保持登录态。
- 首次使用：`auth.whoami.initialized` 判断是否需要初始化 → 需要就 `auth.setup` 建 Owner
  → 再走 HTTP 登录。**不靠猜数据库文件是否存在。**
- 顺序是硬的：**没有活动 Owner 时 `serve` 拒绝启动**（`internal/cli/cli.go` 里直接报
  「还没有活动 Owner」），所以建 Owner 必须排在任何 `service.start` 之前。全新安装的数据目录
  是空的，App 若不自带初始化入口，会出现「服务点了没反应」这种看似服务层故障的现象。
- 远程：填 https 地址 → `GET /healthz` 探活 → 登录。失败要区分「地址错 / 证书错 / 不兼容 / 不可达」。

## 6. 本机服务生命周期

- **不做前台服务**：服务生命周期 = App 进程生命周期。App 被杀，本机服务随之结束，
  正在生成的回复中断并显式标注；远程连接不受影响。
- **端口自动选**（`127.0.0.1:0`）：ipc 从 serve 的启动输出取实际地址，`system.status` 报实际值，
  App 每次在运行时读取，不落盘。**注意默认配置是固定端口 `127.0.0.1:8090`**，所以 Shell 每次
  启动都要把 `listen` 钉成 `127.0.0.1:0`——这一条漏了，全新安装就会悄悄跑在 8090 上。
- **不盲目 spawn**：先 `system.status`，在跑就复用，否则启动。两个 serve 指向同一数据目录会锁库。
- **版本不一致自动重启服务**（App 升级后残留的旧二进制不允许继续跑）。
- 服务日志页**待定**（依赖 UI 规范）；ipc 的 `service.logs` 能力现成。
- **子进程管道必须容错**：ipc 进程死掉后读 stdout/stderr 会立刻 EOF 或抛 `IOException`，
  而 Android 上**任何线程**的未捕获异常都会杀掉整个 App；所以读写线程一律就地吞掉异常，
  转入「连接已断开」状态，由上层决定重连或重建。这条在真机上踩到过，不是假想风险。

## 7. 本机与远程链路已实测（2026-11-29）

真机（荣耀 Magic8，arm64）上用内置自检（debug 变体，验完即删）跑通两条路：
「APK 内的 Go 后端 ↔ Kotlin 壳」与「Kotlin 壳 ↔ 远程 HTTPS 服务端」。
以下均为实测结论，不是设计推断：

| 验证项 | 结果 |
| --- | --- |
| 二进制可执行 | 从 `jniLibs/arm64-v8a/libchatd.so` 释放到 `nativeLibraryDir` 后可直接 `exec`，SELinux 未拦 |
| ipc 握手 | `system.capabilities` 返回 `ipcVersion=1`、`platform=android`、22 个方法 |
| 管理面登录 | `auth.whoami` → `auth.setup` 建 Owner 通过；`auth.login` 分支同样通过，并观察到滑动续期 |
| 登录态跨进程复用 | SIGKILL ipc 进程后重拉，仍 `authenticated=true`；`sessions/ipc.json` 248 字节、权限 `0600` |
| 服务启停 | `service.start` 拉起 `serve` 并绑定回环端口，`/healthz` 返回 200；`service.stop` 干净退出、子进程回收 |
| 数据面登录 | `POST /api/v1/auth/login` 拿到 Cookie 与 CSRF；`GET /auth/me` 仅凭 Cookie 换回身份 |
| CSRF 拦截 | 不带 `X-CSRF-Token` 的写请求返回 403 `invalid_csrf`；带头才 200 |
| 流式回复 | `POST /api/v1/stream` 首事件 190–400ms，8 个事件走到 `message_stop`、正文「链路打通」、`stop_reason=end_turn`；中途会夹一个 `ping` 帧 |
| 流式连接器 | 产品自己的 `stream/`（`SseDecoder` + `StreamEventParser` + `StreamClient`）在真机上跑通：`ping` 被丢弃、6 类事件齐全、正文 4 字、`stop_reason=END_TURN`，首事件 206ms |
| 业务读写 | `PUT`/`DELETE /api/v1/settings/api-key`、`GET /api/v1/chats` 均 200，Key 写入后清除、`hasApiKey` 回到 false |
| 会话版本锁 | 建会话 201/v1 → 整包重读与提交的 JSON 完全一致（含客户端未建模的字段）→ 改名保留消息 → 用旧版本 PUT 拿到 409 `version_conflict` → 列表显示新标题 → 删除 204、再读 404 |
| 消息模型 | 类型化视图读写真机会话：合成数据在会话/消息/附件/块四层各塞一个未知键，整包往返后逐键保留；读 Web 端真实会话（含「重新生成」的版本）解析出 2 个兄弟版本、选中位与界面的 `1/2` 对得上，原样写回后 JSON 零改动 |
| 回复归并 | 真服务端流经产品自己的 `applyEvent` 归并成消息：6 类事件、块=1、正文 4 字；`settleReply` 后 `status=done`、`end_turn` 不可续写；`toRequestMessages` 组装的 `messages` 与实发请求逐键相等 |
| 状态层 | 真版本锁下走完「列表 → 打开 → 收尾 → 改名 → 删除」：遗留 `streaming` 回复打开即变 `stopped`、思考块收尾时间取会话 `updatedAt`，收尾经一次 PUT 落盘（服务端读回仍是 `stopped`），改名与删除同步列表，删完读回 404 |
| 发送与流式 | 真发三轮：首轮 `end_turn`、服务端按 `title.enabled` 下发标题且落盘一致（标题由模型生成，不是本地截断）；第二轮开深度思考拿到 1 个带签名的思考块；第三轮在第一个正文字符到达后点停止，内存与落盘都是 `stopped`；三轮会话删除后读回 404 |
| 派生动作 | 远程测试账号上逐条真跑：重新生成在原提问下加兄弟版本、旧回答逐字未改；编辑首条提问换成新根分支、旧问答整棵可切回；切版本两个方向都驱动可见路径并落盘；续写把停在第 1 字的回复接着写完（392 字、2 个块），快照沿用原回复。Web 端对应的 `2/2`、提问 `1/2` 与实际数据一致 |
| 附件上传 | 自检里现画一张 96×96 PNG 走真实 `POST /api/v1/files`：上传拿到 id、`serverId` 写回并落盘、`imageSizeChecked=true`，再把原件下载回来与上传字节逐字节比对一致；带 image 块发送后模型答出颜色，Web 端能看到图片 |
| 历史导入导出 | 远程账号上真跑「导出 → 清空 → 导入」：导出的 ZIP 首个条目是 manifest、会话条目与服务端列表一一对应、图片原件在包内（K11）；清空后列表与服务端都为空、`DELETE /files` 已执行（K12）；导入回来的会话 id/标题/消息正文与导出前一致，附件换新 id、`serverId` 为空、原件仍能逐字节下载（K13）。另用 Web 端自己的 `zipReader`/`schema`/`toLocal` 读 Android 导出的包（含分支、思考、搜索、读链接签名、错误与拒绝模板）通过，反向由 Web 的 `toArchive`/`zipWriter` 造包、Android 导入也通过 |
| 系统信息快照 | `latest_reminder` 按 `<日期>,<星期>,<地点>,<平台>,<语言>` 拼装；平台槽写 `Android` 时上游 400（错误原文点名只接受 `App` 或 `Web`），改 `App` 后 200 并带回标题——这一格的值是上游校验的，不是我们随便定的 |
| 跨客户端写入 | Android 在远程测试账号上发的会话能在 Web 端原样打开；同一条会话被 Android 重新 `GET` 读回，消息条数与类型化解析都对得上 |
| 设置与 Key | `GET/PUT /settings` 往返：服务端不认识的自定义键原样存活；Key 写入后 `hasApiKey=true`；服务端拿它请求一次 DeepSeek 的 verify 返回 204；清除后立即 `false` |
| 远程 HTTPS | `https://<host>.ts.net/healthz` 200、HTTP/2、TLS 1.3（Let's Encrypt 证书被系统信任）；同一域名的明文请求被网络安全策略拦截（`CLEARTEXT … not permitted`）；登录、设置、写 Key、verify、流式、会话列表全通 |
| 跨客户端一致 | App 写入的 Key 在同一测试账号上活过进程重启（再跑一次 `hasApiKey=true`）；Web 端建的会话在 App 的远程列表里以 `条数=1` 出现 |
| 动态端口 | 配置写 `127.0.0.1:0`，`service.start` 回报内核分配的真实端口（实测 35417、36251），`/healthz` 与数据面都能连上；驻留期间用同机浏览器（小窗模式）直连该端口同样返回页面，说明端口是真的在监听，不是 App 内部自连接 |
| 进程不泄漏 | 驻留后 `ps` 可见两层子进程（App → ipc → serve），`am force-stop` 后两个 `libchatd.so` 全部消失 |
| Activity 重建 | 小窗模式反复进出触发 5 次 `onCreate`（App pid 不变），`spawn ipc` 只有 1 次；两次 `service.start` 报同一个 serve pid 与端口 → 进程级单例成立 |
| 依赖注入 | Hilt 注入的 `LocalServer`/`OkHttpClient`/数据目录在界面与自检里都拿到同一实例；重建 3 次 `onCreate` 仍只 `spawn ipc` 1 次 |
| 界面接线（3a-1 第一步） | 真机上从连接页走真链路：本机登录后「已连接」页显示本次 `127.0.0.1:<随机端口>`、账号与真实会话条数；`am force-stop` 后重开自动恢复、不弹登录；旋转与进出小窗仍是同一连接（产品 Activity 已去掉 `configChanges`）；退出登录后能用同一密码再登；远程用同一套界面登录 tailnet 服务端，列表与设置来自该账号 |
| 凭据加密 | Keystore AES-GCM：同一明文两次密文不同（IV 随机）；换 AAD、改动密文一位都抛 `AEADBadTagException` |
| 数据面登录态跨进程 | 登录后加密落盘 → `am force-stop` → 重启：磁盘凭据解密成功、`/auth/me` 200；serve 端口 35981 → 39901 变了仍有效（cookie 按 host 复用，不认端口） |
| 页对齐 | 二进制 `LOAD` 段 16 KB 对齐（`0x4000`），满足 Android 15+ 要求 |

「不留孤儿」的机制是 **stdin EOF**，不是信号：父进程一死，内核关掉管道写端，ipc 读到 EOF
走优雅退出并回收 `serve`。`Pdeathsig` 只在 ipc 自己被 `SIGKILL` 时兜底（见 `docs/ipc.md` §4.9）。

登录还有一个容易被读错的地方：`POST /auth/login` 的响应是 `sessionResponse`，只有
user/csrf/expiresAt，**没有 `hasApiKey`**（只有 `/auth/me` 的 `meResponse` 带）。
所以 `SessionManager.login` 登录成功后会再打一次 `/auth/me`：既拿准确状态，也顺手证明
cookie 真的进了 CookieJar。

JVM 单测 193 条（`gradle :app:testDebugUnitTest`）覆盖档案原子写、凭据往返与失败归一、
CookieJar 的同名覆盖/过期/不串味、用 MockWebServer 断言「登录 → 换实例恢复」与
「CSRF 失效自动重取」的**请求序列**，SSE 分帧与事件映射的宽松/严格边界
（`ping` 与未知类型丢弃、工具块原样透传、提前 EOF 归为 `interrupted`），
会话 CRUD 的版本语义（串行保存、409 不覆盖、创建冲突回退、删除 404 视同成功）、
「Web 写的会话整包往返不丢字段」、消息模型的读-改-写保真（会话/消息/块/附件各层的未知键、
未知角色与未知块原样保留，只读一遍不改任何键）、分支算法的逐条对齐（线性规范化、中间插分支、
根分支切换、只允许切当前路径上的兄弟、版本分组）、
回复归并（块增量与下标映射、思考块起止时间、拒绝轮次丢弃正文、续写资格）与请求上下文
（成对筛选、附件文件块、读链接签名、系统信息快照去重）、会话外壳的竞态（读取期间改名不被旧快照
覆盖、删除前等在途保存收尾、删除期间不再写回、保存失败可重试、缓存淘汰跳过未保存）、
发送与流式（占位回复、增量归并、只在开始与收尾落盘、停止后不再写、删除生成中的会话不写回、
错误归类、迟到标题作废、请求体随开关变化）、派生动作（重新生成加兄弟版本、编辑提问换根分支、
切版本只动选中位、续写追加块并沿用原快照）、附件（上传前后 serverId 写回与落盘、只有附件没有
文字、上传失败归 `upload` 并区分可重试、`file_id` 失效后清 id 自动重发、没有原件的附件不进请求）、
原件存储（写入读回、临时文件收尾、id 不能穿越目录）与系统信息快照的格式（本地时区、平台槽、语言），
以及设置的整包偏好语义（改一个键不丢别的键、verify 的 401 不被当成会话过期、空白 Key 在本地就被挡住）、
历史导入导出（ZIP32 的 STORE/DEFLATE 读写与 CRC/路径穿越/重复条目拒绝、归档 schema 的严格容器与
宽松片段、清单版本、UTC 时间的日历校验、消息树按父优先编号与当前分支还原、状态与模板映射、
引用标记剥除、导出→ZIP→读回→导入的往返、导入期间的写动作全拒绝、导入失败旧数据不动且只回滚
新上传的附件、清空历史逐条删除并清空附件、导出时会话消失则整次失败）、
草稿（文字按会话分开、空草稿不占位子、选中即上传且没传完不许发、已有会话里再发一轮直接用
草稿的 serverId 且原件落盘、整批校验的后缀/体积/数量、移除附件删服务端原件、
删除会话与整库替换连草稿一起丢）与上传扩展名白名单的边界。

本节覆盖**鉴权与数据面**（本机与远程）。附件上传、语音、Markdown/公式/Mermaid 渲染、
多账号切换、升级安装、备份恢复都不在此列，不要拿它当「Android 端已可用」的依据。
远程的实测环境是用户自建服务端 + tailnet 域名证书；公网 VPS、自签证书、反向代理前缀
这些变体没有验过。

## 8. 界面结构

- **主界面是聊天**：顶栏、消息流、药丸输入区、底部 AI 生成提示；会话历史走抽屉；不设管理类底部 tab。
- **设置**第一组是「服务器」：显示当前连接，可切换、添加远程。
  选中本机时挂服务状态/启停/监听/版本/数据目录、本机账户、备份；选中远程时只有地址、状态、登录账户。
- 静态示意共 43 张，位于 `docs/android/mockups/screens/`（启动 7、本机 13、远程 6、设置 8、聊天 9）；
  如何看、如何渲染截图、`assets/` 里的图怎么来的，见 `docs/android/mockups/README.md`。
- 聊天这一组（11/12 + 37–43）已涵盖：
  - **37 有消息**：思考折叠条（收起）、正文、来源条（3 圆标 +「N 个网页」）、底部两行（左复制/朗读、右重新生成；第二行分支 `n / n`）、输入卡。
    正文左右留白 24dp、用户气泡贴右 16dp（比正文多探出 8dp），气泡左半圆、右圆角方形、右下角最小；顶栏 66dp、标题左对齐。
  - **38 长按菜单**：复制、选择文本、重新生成、朗读。无遮罩，浮卡分层。不做赞踩、分享、更多。
  - **39 文本选中**：整条正文进选中态，行块左右对齐、仅末行按文字宽度收；两个 Android 默认水滴手柄；浮条「复制 / 全选」。
  - **40/41 按住说话**：底部升起渐变（录音蓝 `#76a2f5`、取消红 `#f3b4b4` 为底），白色/红色提示语 + 波形刻度；按住期间输入卡隐藏。
  - **42 来源卡**：底部抽屉，标题「搜索结果」+ 关闭，三条来源（站点/日期/标题/摘要）带序号角标，**不给任何一条加选中态**。
  - **43 站内浏览**：只有 App 顶栏（关闭 / 网页标题 / 用外部浏览器打开），内容就是网页本身。
- **未出的状态**：流式过程中（逐字增长的那几秒）还没有稿子，见 §11。本批稿只定结构，像素细节实现时按真机再调。

## 9. 工程形态

- **原生 Compose**，不复用 Web UI。WebView 仅在渲染 Mermaid 时使用（见渲染文档）。
- **单模块 `:app` + 包分层**：`ipc/`、`data/`、`render/`、`ui/`。不提前拆多模块。
- **version catalog** 统一依赖（`android/gradle/libs.versions.toml`），**Hilt（KSP）** 做依赖注入
  （为交接给协作者，采用标准工具）。已落地版本：AGP 8.7.3 / Kotlin 2.0.21 / KSP 2.0.21-1.0.27 /
  Hilt 2.52 / OkHttp 4.12.0 / kotlinx-serialization 1.7.3 / 协程 1.9.0 / activity 1.9.3 /
  Compose BOM 2024.12.01（ui 1.7.6、material3 1.3.1）/ navigation 2.8.5 / hilt-navigation 1.2.0。
  Compose 编译器是 Kotlin 2.0 起的独立插件（`org.jetbrains.kotlin.plugin.compose`，版本跟 kotlin 一致），
  **不写** `composeOptions.kotlinCompilerExtensionVersion`。界面基类是 `ComponentActivity`
  （Hilt 2.52 的注解处理器明确拒绝裸 `Activity`，实测报错），Compose 由 `setContent` 挂载，单 Activity。
- **进程级单例五个**，全在 `di/AppModule.kt`：`LocalServer`（ipc 持有者）、`ChatRuntime`
  （当前连接 + 状态层 + 设置快照 + `client.log`）、`OkHttpClient`、`@DataDir File`、
  `@NativeBinary File`；另有 `ProfileStore` 与 `SecretBox` 两个单例。
  界面只注入、不构造——小窗反复进出实测触发 5 次 `onCreate`，手工 new 的单例会跟着界面重建。
  `ChatRuntime` 放进程级是因为它装着**正在流的回复、在途上传与草稿**：网页端的对应物是模块级
  zustand 单例；挂到 ViewModel 上则「按返回把聊天目标弹出」就等于掐断流
  （navigation-compose 会 clear 该目标的 ViewModel），助手消息停在半句、收尾没落盘（服务端没有副本）。
  它不持有 Context/Activity，也不存界面状态（焦点、滚动、弹窗留在 Compose），换设计稿不碰它。
- **`data/` 现状**：`profile/`（档案与账号落盘，临时文件 + fsync + rename）、
  `crypto/`（Keystore AES-GCM，AAD 绑定账号）、`auth/`（cookie 加密落盘、登录态恢复、
  每账号一套 CookieJar）、`net/`（ServerTarget 决议、ApiClient、CSRF 失效自动重取）、
  `stream/`（SSE 分帧、事件映射、流式客户端与失败分类）、
  `chat/`（会话 CRUD、内存版本簿与串行保存；会话本体按原样 JSON 搬运）、
  `model/`（消息/块/附件/引用/用量的类型化视图，持有原始 JSON、未知键不丢；
  分支算法照搬 `branches.ts`）、
  `reply/`（流式事件归并进消息、收尾与续写资格、请求上下文组装、生成请求体与系统信息快照，
  照搬 `reply.ts`）、
  `files/`（原件存储、multipart 上传、purpose 表；对标网页端的附件管线）、
  `history/`（归档 v3：ZIP32 读写与校验、schema、归档↔本地消息转换、暂存与换 ID、
  导入导出入口；逐条对照 `src/services/chat/history/`）、
  `state/`（会话列表/打开/改名/删除与落盘、发送与流式、停止、自动标题、
  重新生成/编辑提问/切版本/续写、附件补传与失效重传；草稿按会话存文字与附件、选中即上传；
  保存串行、删除期间不写回、缓存淘汰）、
  `settings/`（偏好白名单视图、Key 增删校验、verify 的错误归类）。
  状态层的会话、生成、派生动作、附件、草稿与历史导入导出都已按 `store.ts` 语义落地
  （缺上传前图片缩放与「删除会话时清理不再引用的附件」）；
  `runtime/`（`ChatRuntime`：冷启动恢复、本机/远程连接、硬重置、设置快照）与 `ui/`
  （Compose 壳、连接页、只摆事实的「已连接」页）已接上真链路。
  3a-1 界面进度：连接页完成；会话列表、聊天、附件、设置是后续小步。
- **监听地址钉 `127.0.0.1:0` 已从界面移进 `LocalServer.connect()`**：`config.json` 会随卸载重装、
  清理数据被重建，默认值 8090 随时可能回来，所以每拉起一个 ipc 就重钉一次（一次空转 RPC），
  而不是在某个 `onCreate` 里钉一次。
- **i18n 构建时生成**（**尚未实现**）：从 `src/i18n/zh.ts`、`en.ts` 生成 `strings.xml`
  （`values/` 英文、`values-zh/` 中文），保留 `{name}` 占位符并标 `formatted="false"`，key 转 snake_case；
  两端 key 集合不一致则构建失败。3a-1 的界面文案目前是硬编码中文，等照设计稿重做界面那一轮一起迁。
- **版本号**：`versionName` 取自 `package.json`（与 Go 二进制同源），
  `versionCode = major*10000 + minor*100 + patch`。
- **签名与 CI 延后**：v1 用 debug 签名本地出包；正式 keystore 与 GitHub Actions 等要分发时再做。
- **测试不过度**：JVM 单测跑纯逻辑（解析、WAV、序列化兼容），界面靠真机手测；
  仅 arm64，不做 instrumented test。渲染 golden 语料**延后**，理由见渲染文档。
- **真机自检是开发期脚手架，不是长期测试设施**：它验证的是「壳 ↔ 后端」这条链路本身，
  链路稳定、聊天界面成型后应随某个提交**整体移除**——删 `app/src/debug/` 与 debug 的
  `buildConfigField` 即可，`main` 里没有任何引用（这是当初坚持放在 debug 源集的唯一理由：
  让删除是「删一个目录」，而不是「改主代码」）。
  使用期间一直装 debug 包即可；`VERIFY_API_KEY` 只在 debug 的 `buildConfigField` 里，
  正式包不含自检代码与测试凭据。
  自检**假定数据目录为空**（它自己 `auth.setup` 一个 `owner`，数据面还要用同一密码走 HTTP 登录），
  目录里已有别的账户时会在 L2 直接失败——先 `adb shell pm clear com.elegantgx.deepseek` 再跑。
- **日志与隐私**：不引入任何统计或崩溃上报 SDK；异常只进 logcat；App 只连用户指定的服务器与回环地址。
- 包名 `com.elegantgx.deepseek`；minSdk 26，targetSdk 35，仅 `arm64-v8a`；锁竖屏。

## 10. 明确不做

- WebView 承载聊天主界面（历史方案，已废弃）。
- 离线缓存与本地数据库镜像。
- 赞/踩（服务端无反馈接口，不放假按钮）；分享（将来形态是「生图 + 独立页面」）。
- 前台服务与后台保活。
- 崩溃上报、埋点、遥测。
- 远程运维 / SSH / 远程终端。
- 复制任何官方 App 的代码或资源；字体、JS bundle 一律取上游开源来源。

## 11. 待定

已定（曾有歧义、现已拍板）：

- 语音是**长按说话、上滑取消**（40/41），不做点按切换。
- 文本选择是**整条可选**（39）；局部字符级选区不做。
- 引用来源卡是**底部抽屉**（42），条目不设选中态。
- 站内浏览**只有 App 顶栏**（43），网页内容就是原版页面。
- **本机服务的启动时机跟着「服务器选择」**：用户选本机（首次初始化，以及以后每次选中）才启动
  `libchatd`/`serve`；选远程时不应启动。**当前缺口**：已经因本机连接起过的服务，切到远程不会停，
  真机上表现为「连远程时本机服务还在跑」——`ChatRuntime` 现在只建不撤，这条待补。
- **界面第一步只求可用**：3a-1 用已经定型的 `data/` 状态层搭一个不套设计稿的骨架
  （会话列表、输入、发送、附件卡片的上传中/失败两态），先确认「状态层真的能被界面驱动」；
  视觉从 3a-2 起按 `docs/android/mockups/` 逐屏做。

仍待定：

1. **聊天的其余状态没有稿**：流式中（纯文本推进）、思考展开、长代码块、表格、公式、错误/重试、发送失败、附件卡片。实现这些之前先补稿。
2. 服务日志页做不做。
3. 分享（将来形态：生图 + 独立页面）。
4. 像素级细节（间距、字号、暗色取值）以这批稿为起点，实现时按真机再调。
