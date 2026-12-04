# AGENTS.md

> 本文件每次会话都会注入，只放「每个 agent 必须先知道的事」。
> 具体细节按需读 `docs/`，不要往这里堆实现细节、验收记录和试错过程。

## 1. 项目

- `chat-deepseek`：**Go 自托管服务端 + React Web 客户端**，服务端保存账户、会话、附件、设置和 API Key；浏览器不再保存聊天或 Key，也不用 localStorage/IndexedDB。
- 能力：账户登录、多会话与消息分支、流式回复、深度思考、联网搜索、附件、Markdown/代码高亮/KaTeX/Mermaid、中英双语、明暗主题、移动端、语音、历史导入导出。
- 技术栈：React 18.3、TypeScript 7（strict）、rspack 2、zustand、fflate、katex、prismjs、mermaid；Go 1.27+、SQLite（`modernc.org/sqlite`）、Argon2id、AES-GCM；Android 用 Kotlin 2.0.21 + Compose（Material3）、Hilt/KSP、OkHttp。
- 运行：Node 22.12+、pnpm、Go 1.27+；前端 dev 8090，Go dev 8091。GNU/Linux 为主要目标，Windows/macOS 也发布。
- 版本 `0.1.5-official0.1.4`，MIT。
- 部署：便携二进制（`go:embed` 内嵌 Web UI）+ 同级 `data/`，普通用户运行；只通过 HTTP 访问，`file://` 不再支持。
- 桌面端：`desktop/` 是 Electron 应用，经本机 `ipc` 管理服务；浏览器仍只走 `/api/v1`。

## 2. Git

- 远程：`origin` 是日常推送的 fork，`upstream` 是只读的上游 `deepseek-ai/chat-demo`；具体地址以本地 git 配置为准，**不要写进仓库文档**。
- `main` 只镜像上游，不开发、不在上面提交；日常在 `feature/*`；冲突只在 feature 分支解决。
- 同步上游：`git switch main && git pull --ff-only && git push origin main`，再回 feature 分支 `git merge main`。
- 上游 tag 原样镜像；自己的发布 tag 带 `v`：`v<版本>-official<上游版本>`。
- 若本机 `ssh` / `git push` 因系统 ssh 配置权限报错，可临时用 `git config core.sshCommand "ssh -F /dev/null"` 绕过；这类本机配置不要提交。
- `feature/dev` 已推送，不要重写已推送历史。
- 未明确要求时：不 commit、不改版本号、不动 `dist/`。
- 仓库有协作者：文档与提交里不写个人仓库地址、主机名、用户名、内网/代理地址、绝对家目录路径；示例统一用 `<user>` / `~/`。

## 3. 目录速查

```text
.github/workflows/       手动发布（Linux/Windows/macOS/Android 各自独立）
src/                     React 前端
  app/                   外壳、主题、视口、全局样式
  components/            base、chatInput、messages、markdown、search、auth、session、settings、sider、files
  services/              api（client/SSE/files）、chat（store/reply/branches/db/drafts/backup/history）、settings、attachments、speech
  i18n/                  zh.ts（key 源头）、en.ts、index.ts
  utils/ assets/         工具、favicon、DM Sans 字体与许可证
desktop/                 Electron 桌面端（主进程 + 渲染层，经 `ipc` 管服务）
android/                 原生 Kotlin + Compose 客户端（本机 ipc + `/api/v1`）
cmd/chat-deepseek/       CLI 入口
internal/                config/database/account/auth/secret/settings/chat/filestore/backup/service/deepseek/server/webui/cli
docs/                    架构、桌面端、运维细节（见 §8）
```

- `README.md` 是唯一用户文档（中文）；不要再加英文版。
- 聊天历史格式细节在 `src/services/chat/history/README.md`。
- 代码风格由 oxfmt 决定（单引号、无分号、es5 尾逗号、100 列、2 空格）；Go 遵循 `gofmt`。
- `src` 约 21k 行；最大文件 `src/services/chat/store.ts`（约 1.1k 行）。

## 4. 不可破坏的契约

- **CLI 文本输出是契约**：`user list`、`whoami`、`backup list`、`备份已写入 <path>`、`serve` 启动前缀、`version` 格式都不能随意改；`info` 输出固定 `key=value`。改格式必须同步 README 与所有解析这些输出的调用方。
- **退出码**：0 成功、1 运行错误、2 用法错误、3 未登录/过期、4 权限不足。
- **设置与 Key**：Key 只在服务端加密保存（AES-GCM + `master.key`），不返回前端、不写日志；API 地址由服务端 `--api-origin`/`config.json` 控制，前端没有编译期地址。
- **存储**：SQLite 是唯一数据源；前端只用 HttpOnly Cookie + 内存 CSRF，不引入 localStorage/IndexedDB；会话保存按 `version` 串行，409 不静默覆盖。
- **附件**：附件 `id` = 服务端文件 ID；服务端代理再换 DeepSeek `file_id`，不要恢复前端直传 DeepSeek 的旧路径。
- **备份**：服务运行或存在 `chat.db-wal`/`chat.db-shm` 时拒绝备份与恢复；`backup_dir` 优先级 `--backup-dir` > `config.json` > `data/backups`。
- **i18n**：所有用户可见文案走 `zh.ts` / `en.ts`，key 增删两边同步；`TranslationKey` 以 `zh.ts` 为准。
- **窗口外观**：标题栏、边框、对话框标题栏用系统原生，不做 frameless/透明顶层窗口/自绘外壳。
  Linux Wayland 会话里装饰由 Chromium 自绘（灰底方角），属既定取舍，不要为它去切 Ozone 平台
  （`appendSwitch` 只影响子进程，会让 GPU 崩在混合平台上，见 `desktop/README.md`）。
- **构建产物**：`internal/webui/dist/*` 不提交；改前端后要 `pnpm build` 才会进二进制。

## 5. 开发与验证

```sh
pnpm type && pnpm lint && pnpm build
go test ./... && go vet ./...
```

- 前端开发：先 `go run ./cmd/chat-deepseek serve --data-dir ./data-dev --listen 127.0.0.1:8091 --no-browser`，再 `pnpm dev`（8090 代理 `/api`）。
- 前端没有自动化测试；Go 有。新增前端测试框架前先问。
- 手动冒烟、CLI/桌面端验收清单、fake systemd/ssh 做法、发布流水线、环境限制见 `docs/operations.md`，按改动范围挑条目。
- 旧代码里的 `TODO`/`FIXME` 视为噪音，新代码不要留。

## 6. 高风险点

- `store.ts` 的 `historyEpoch`/`deletingSessions`/`unsavedSessions`/`pendingFiles`/`importingHistory` 等互相配合防竞态；新增动作必须复用，否则会「删除后写回」「导入覆盖新消息」。
- 消息树：`parentId`/`selectedChildId` 必须一致；新分支用 `appendBranch`，切换用 `selectVersion`，不要手改 `messages`。
- 上下文规则集中在 `reply.ts`；改它会影响继续生成、历史导入、重新生成，需一起验证。
- 流式只按动画帧刷内存，离开页面 `bindChatPersistence` 才 flush；新字段要能随 `persist`/`settleReply` 落盘。
- 历史替换会中止生成、清草稿与缓存；导入先上传新附件再由 `POST /import` 单事务替换，失败时旧数据不能动。
- 安全拒绝（`stop_reason: refusal`）丢弃已下发的思考与正文，只留模板；拒绝轮次不进上下文。
- `db.ts` 的 `versions`/`queues`：同一会话串行 PUT，新保存路径不能绕过 `saveSession`。
- 单个会话删除只清理不再被引用的附件；清空全部历史才调 `DELETE /files`。

## 7. 协作约定

- 流程：确认目标与验收 → 读相关模块与数据流 → 给影响面/方案 → 实现 → 门禁 → 按范围冒烟 → 汇报风险与未覆盖项。
- 大改动优先用子 agent，并给出**互不重叠的文件所有权**；root 负责接口钉死、验收、集成与最终 diff 复审。子 agent 不要 commit。
- 交付前必须自己跑门禁，并独立核对测试/ diff，不能只信子 agent 的汇报。
- 需要先确认的典型问题：功能扩展/UI 改版/底层重构？要不要兼容上游后续合并？是否允许新依赖或测试框架？验收用演示、截图还是自动化测试？
- 注释与文档用中文，解释「为什么」；不要复述代码。
- 不要为了通过检查而改测试断言；行为变了先改行为再改测试。

## 8. 状态与文档索引

当前（2026-12-02）：

- v1 服务端可用：账户/组、登录/CSRF、设置与 Key 加密、会话版本锁、附件、DeepSeek 代理、Web UI 嵌入、`info`/`config set`/`service`/`backup` 均已完成；`go test ./...`、`go vet ./...` 通过。
- 前端：`pnpm type`、`pnpm lint`、`pnpm build` 通过。无自动化测试。
- **桌面端是 Electron**（`desktop/`）：主进程管窗口、单实例与请求转发，渲染层是独立 React 页面。
  渲染层与主进程的桥是 `ipc`；浏览器仍只走 `/api/v1`，两条通道不要混用。
- `ipc` 控制面（`internal/ipc` + `docs/ipc.md`）已经可用：状态/能力/配置投影与写入、备份增删列、
  服务启停/安装与日志事件流、`auth.*` 登录态、`account.*` 账户管理；`ipcVersion` 为 1，
  新增方法算兼容增量。登录态沿用 CLI 会话文件但归属 ipc 进程，TTL 12 小时滑动续期。
- 桌面端视觉已定稿（`docs/desktop-visual.md`），设计系统在 `desktop/renderer/ui/`，
  四个页面（服务/账户/备份/设置）已接真实 `ipc`，浏览器里由 `app/mock-host.ts` 顶着同一份契约。
- **Android 是原生 Kotlin + Compose 客户端**（`docs/android-product.md`、`docs/android-render.md`）：
  主界面是聊天（对标 DeepSeek 官方 App）；服务器可选（本机 / 远程自建服务端）；
  业务数据一律走 HTTP `/api/v1`，本机服务另有一份 **Android 自己的 ipc** 管启停/账户/备份/主机参数；
  本机仅监听回环、不能当服务端。**远程服务器只登录 + 聊天，App 不代管**。
  **本机链路已在真机实测通过**：APK 内的 Go 二进制可执行、ipc 握手、登录态跨进程复用、
  `serve` 启停、`/api/v1` 的 Cookie + CSRF 鉴权与流式回复均通（清单见产品文档 §7）。
  连同 Activity 重建（小窗反复进出触发 5 次 `onCreate`，ipc 只拉起 1 次）都已实测。
  界面已开始：Compose 壳 + 连接流程已在真机走通真 ipc 与真 `/api/v1`；
  导航不再按三个粗阶段分叉，而是 45 个路由的显式状态机（出口表是事实源）。
  会话列表/聊天/附件/设置按 `docs/android/mockups/` 的结构铺交互（3a-1 不套视觉），3a-1 只求可用。依赖底座：version catalog、Hilt(KSP) 提供进程级单例
  （`LocalServer`/`ChatRuntime`/`OkHttpClient`/数据目录）、Compose BOM 2024.12.01 + Material3、
  navigation-compose + hilt-navigation-compose，界面基类是 `ComponentActivity`。
  `data/` 已有：档案与账号落盘（`profile/`）、Keystore AES-GCM 凭据（`crypto/`）、
  登录态恢复与每账号 CookieJar（`auth/`）、ServerTarget/ApiClient/CSRF 重取（`net/`）、
  SSE 分帧与事件映射 + 流式客户端（`stream/`）、
  会话 CRUD 与版本锁（`chat/`，会话本体按原样 JSON 搬运）、
  消息与分支（`model/`，类型化视图持有原始 JSON、未知键不丢；`branches.ts` 逐条移植）、
  回复归并与请求上下文、生成请求体与系统信息快照（`reply/`，照搬 `reply.ts`）、
  附件原件存储与上传（`files/`，本地原件 + multipart 上传 + purpose 表）、
  会话状态层（`state/`，列表/打开/改名/删除、发送与流式、停止、自动标题、
  重新生成/编辑提问/切版本/续写、附件补传与失效重传、草稿按会话存文字与附件且选中即上传；
  保存串行与删除期间不写回）、
  设置与 API Key（`settings/`，偏好未知键原样保留），
  历史导入导出（`data/history/`，归档 v3：ZIP 读写校验、schema、归档↔本地转换、暂存换 ID、
  导入/导出/清空三个入口，语义照搬 `src/services/chat/history/` 与 `backup.ts`），
  界面状态机（`data/connection/`：`Route` 45 个路由、`UiEvent`、纯函数 `transition` 照 47 屏出口表、
  命令表 `effects`、执行器 `ConnectionController`、可 fake 的 `ConnectionPort`；
  **服务器是屏的属性**：本机屏是 `LocalRoute` 没有地址落脚点，远程屏是 `RemoteRoute` 地址必填，
  通用屏自带 `Server`（`Local` / `Remote(地址)`），`UiState` 里没有 `origin` 字段），
  本机流程的两条硬规则：**先服务、后登录**（02 → 03/09/46/11，46 只在 `serve` 已跑时出现，
  登录不再顺手起服务）；**本机登录 = ipc 管理面 + HTTP 数据面**（一次密码；普通 `User`
  只跳过管理面、不挡聊天）。冷启动按 `lastUsedAt` **回到上次那台**（不看 cookie；登出只清
  当前那台），无凭据落 46/16、有凭据被拒才贴「登录已过期」。
  连接执行器（`data/runtime/`，`ChatRuntime` 实现 `ConnectionPort`：冷启动恢复、本机/远程连接、
  起停 serve、硬重置、设置快照；远程会话恢复对网络错误重试 2 次并带
  8s `callTimeout` 封顶 DNS，45 的「重连」用已存凭据恢复会话而不是只探活，
  19/45 补了 `ProbeFailed` 出口（探活失败清忙碌态，不再无限转圈），2026-12-01 修并真机确认
  （根因是 Tailscale MagicDNS 解析不稳定，Chrome 的 DNS 策略更宽容所以网页能开）），
  564 条 JVM 单测（含「表外的事件一律原样返回」「每一屏都至少有一个出口」
  「挂上忙碌就必须有命令解下来」「登录命令带走当前屏的服务器」「栈里不会混两台服务器」
  「换服务器后返回不落回上一台」与执行器整链 fake 测试；本机入口「先服务、后登录」
  也有专项：服务停着落 09、服务在跑但会话不可用才落 46）；
  界面已按**默认 UI**接上（Material3，无自绘）：一屏一个 Composable，控件一一对 §8.1 的出口表、
  读真数据，没有只为调试而存在的按钮；**45 个路由全部有界面**（01–06、08–14、16、18–36、37–43、
  44–47），`TodoScreen` 目前没有任何路由落在上面。
  其中 11/37 已换成**聊天正文**——真消息列表、草稿、发送/停止、发送后揭示/回到底部、Markdown 排版
  （流式中文字连续追加、120/150/200ms 格式化前缀，见下文）；2026-12-01 真机走通骨架。
  **38/39/42/43 与开源许可（2026-12-01 接上，2026-12-02 真机验收通过）**：38 长按菜单、39 选纯文本、
  42 来源卡、43 站内浏览在稿子里都是「37 上的一层」，3a-1 用 M3 默认浮层/整页表达；
  39 是底部抽屉里选纯文本（标题居中 + 右上 ✕，占屏约 64%；系统选区/浮条复制，
  没有「复制整条」按钮），与稿件一致。
  载荷放路由：`ChatMenu/ChatSelect/SourceCard(server, messageId)`、`ChatBrowse(server, url, title)`，
  事件 `LongPressMessage(id)`/`SelectText(id)`/`OpenSourceCard(id)`/`OpenBrowse(url,title)` 同载荷，
  `UiState` 不再另存聊天选择；38 的「选择文本」用 swap 换成 39，39 返回落 37。
  42 的数据是回复的完整 `sources`（含 deep_search 读过的网页；序号/站点/日期/标题/摘要，
  编号与正文角标同源；`searchResults` 保留给 Web 对齐/测试；点一条 → 43）；
  43 是只放行 http(s) 的 WebView 整页（关闭/标题/外部浏览器，离屏 destroy；
  **已知限制**：网络安全策略只对回环放行明文，非本机 http 来源只能走外部浏览器）。
  37 正文下的「N 个网页」只在定稿后出现，是 42 的入口；**引用角标 2026-12-02 起可点（A′）**：
  定稿角标按稿子 `.cite` 画成浅灰圆角徽标（`InlineContent`，10sp 等宽数字、抬到基线上方、整块可点；
  不再用透明 `LinkAnnotation` + 纯上标数字），点击打开 42，
  **只显示被点的那一条来源**（`Route.SourceCard.sourceIndex`，「N 个网页」入口才是总览）；
  HaliLib 文本是 Compose `BasicText`（不是画布），不需要 fork。42 不新增高亮/自动滚动。
  思考折叠区展开后按块顺序显示「思考 → 搜索 → 思考」，工具调用各占一行中文
  （`replySteps`，修掉边想边搜看起来断成两截的缺口）；**开源许可（2026-12-05 重做）**按许可证分组
  （MIT / Apache-2.0 / BSD / ISC / GPL），组内一行为一个组件，点开整页读 `assets/licenses/` 里的
  许可全文；不再有开发期备注和「仓库根目录 xxx」这种指路。
  **正文渲染第 2 步已真机走通（2026-12-01）**：`render/` 用 commonmark 0.24 解析、
  自写 AST 遍历出纯模型，HaliLib `1.0.0-alpha03` 提供 RichTextString/列表/表格/代码块原语
  （alpha03 是 Kotlin 2.0.21 编的；alpha04 起改用 Kotlin 2.3，接不进本项目）。
  行为对齐表（删除线、引用式链接、原始 HTML、链接白名单、CJK 粗体、codeIndented 替代）与
  引用角标编号都有 JVM 单测。
  **流式呈现已接（2026-12-01 真机确认）**：文字每个增量按纯文本追加，接在最后一个块后面
  （不断段）；按 120/150/200ms（按长度）把前缀全量重解析、轻量档排版（段落/标题/列表/引用/表格正常排，
  代码块不高亮、公式显示源码、Mermaid 按代码块）。流式中不插引用角标，定稿一次插好。
  不做增量 parser；正文超过 20k 字符时流式退回纯文本。
  **2026-12-01 渲染修正（2026-12-02 真机验收通过）**：标题行高（HaliLib 默认无 lineHeight，h1 换行叠行）、
  任务列表勾选框并入第一段、Mermaid 强制 `<text>` 标签/无语言围栏兜底/失败重试与日志。
  真机实测过 Markdown、链接/`mailto:`、引用角标与定稿排版；2026-12-02 正文角标已可点（A′），
  点角标打开 42 只显示该条来源（「N 个网页」才是总览）；42 不新增高亮/自动滚动，真机已验（2026-12-02）。
  **正文渲染第 3 步（代码高亮）已真机走通（2026-12-01）**：`render/CodeHighlight.kt`
  用 Prism4j `app.nekogram:prism4j:2.1.1` 分词（31 种语法 + 别名，未知语言按纯文本；
  不选原版/`dev.snipme:highlights` 的理由与缺口见 `docs/android-render.md` §4 决定 6），
  `render/CodeBlockView.kt` 照 Web 画代码块（语言角标、复制、One Light / Night Owl 配色）。
  **正文渲染第 4–5 步（数学、Mermaid）已真机走通（2026-12-01）**：
  数学用 `ru.noties:jlatexmath-android:0.2.0`（GPL-2.0 + 链接例外）原生排版——commonmark 扩展点解析
  （语义对照 Web 的 micromark-llm-math；34 条解析单测 + 9 条失败分类单测）、行内位图嵌 HaliLib 文本流
  并做基线对齐、块级居中、失败枚举 + 源码降级；
  Mermaid 用 assets 里的 `mermaid.min.js`（11.10.1，MIT）+ 离屏 WebView（SVG→canvas→PNG 经 JS 桥回传），
  内存 24MB/磁盘 64MB 缓存、尺寸占位与失败降级（41 条管线单测 + 3 条识别单测）。
  **流式呈现已接（连续纯文本 + 120/150/200ms 前缀格式化，见上）；2026-12-02 滚动改为官方式揭示：
  发送后以固定速度（一屏约 2.5 秒）滚到用户气泡完全移出，触摸即停、本轮不再恢复；气泡不在
  屏幕内时先瞬移到底部再判断；右下角下箭头只跳一次。思考区改成更小更浅的 5 行滚动窗口，
  思考结束默认收起、手动展开看全文。仅「新到文字淡入」未做（保底高度与防抖已在现有流式呈现里可用）。**
  **20–26 本机管理已接真 ipc**（2026-11-30）：入口、账户列表/创建、备份列表、主机参数、
  非 Owner 权限提示已在真机走通；24 的恢复成功路径已走通，失败分支仍待验收。
  ipc 管理面登录态在 Android 上跨进程保留（2026-12-01 修：退出不再删 `sessions/ipc.json`，
  否则切远程/冷启动后管理面变未登录，20–26 全报权限错误）。
  恢复由 `ChatRuntime` 编排「停 serve → restore → 重钉 :0 → 起 serve」，
  恢复后没会话去 46，失败且服务已停落 09。普通 User 的账户页直接显示权限不足（备份/主机参数是 ipc 能力，不按角色收窄）；
  `ServeNeedLogin` 会把底层屏换成 10，避免从 46 返回落回「服务已停止」。
  **P1.5**：本机账号按服务端 `user.id` 落档，新装路径已真机通过；**不兼容 P1.5 之前的旧档案**
  （开发期清数据即可，未做迁移代码；删兼容层后未重新装机，改动只涉及旧数据分支）。
  06 失败留在 06 贴字，不再被 08 吞掉。
  **27 头像上传（2026-12-05 接上）**：27 显示服务端保存的头像（data URL 解码，失败回退首字母），
  右下角相机角标 → 系统图片选择器 → 中心裁正方形 → 128px WebP 0.9 → `PUT /api/v1/auth/avatar`；
  长按头像可移除（`DsConfirmDialog`），管线对齐 Web `src/utils/avatar.ts`，`ConnectionInfo` 增 `avatar`。
  **远程「断开 → 19 连接」修复（2026-12-05）**：19 的「连接」以前只探 `/healthz` 就直接回 18，
  `_info`/store 都是空的（用户名/头像/偏好丢失、重启才恢复）；现在改为与 45 同一套
  `Effect.ReconnectRemote` 恢复会话（成功回 18、失效去 16、网络失败留 19），19/45 的账户行用
  断开前最后一份身份补；补了 3 条执行器测试。
  **2026-12-05 第三轮真机反馈修正**：弹窗标题/正文改块级居中（`fillMaxWidth`，稿子
  `.modal-title` 是 `text-align:center`）、返回栏标题限宽不压返回键、忙碌态不出现忙碌行也不转圈
  （只把状态卡指示灯换成品牌色，稿件唯一的状态语言是 `.status-dot.is-busy`）、12 抽屉账户行显示真实头像（与 27 共用 `rememberAvatarBitmap`）、
  许可页删掉页领导语只留分组清单；本机状态卡标签改「监听」、11 空态顶栏不显示「新对话」、
  37 思考折叠三态箭头（进行中双箭头/展开向下/收起向右）、已停止回复「继续生成」移到操作行上方。
  **2026-12-05 第二轮真机反馈修正**：27 的头像按压水波纹改成圆形（原来按 75dp 矩形节点画会闪灰块）；
  08 落屏后按 `InitPacing.READY_DISPLAY_MS` 停 2.5s，第三步转圈再交叉淡成对钩（以前落屏即跳 09，
  第三颗对钩等于没画）；确认弹窗（24/25/47）把平台 `Dialog` 的 60% 窗口暗度清零、只留稿子 32%
  遮罩一层（35/36、32/33 也一起变对），47 把 13 画在弹窗下面、24/25 底页复用 23；
  31 删掉自造的「清除已保存的 Key」。
  **27–36 设置子树已接真数据面**（2026-12-01）：27–29 账号页（改用户名/密码走 `/auth/username`、
  `/auth/password`，本地校验照抄服务端规则）；30–33 数据页（导出走 SAF `CreateDocument`，
  导入走 SAF `OpenDocument` 后拷进 `cacheDir` 再交给 `FileZipSource`，删除全部走
  `ChatStore.clearHistory`；API Key 先 `verify` 再保存——31 按稿只有输入 + 确认，没有清除按钮）；34–36 应用页（字号、外观、语言
  写服务端 `preferences`；32/33 与 35/36 是「设置页上盖一层」）。**外观与字号已经真实生效**
  （`DeepseekTheme` 读 `themePreference`，`LocalDensity.fontScale` 乘字号档位）；
  语言已生效（2026-12-02 i18n：生成式 `strings_web.xml` + 手写 `strings_android.xml`、
  `LocaleStore` + `attachBaseContext`/`recreate`、数据层 `UiText`；UI/render/许可/归档描述已迁）。
  新增 `fontSize`/`fontFollowSystem` 两个
  Android 先加的偏好键；Web 保存设置时只写它认识的七个键，会把这两个抹掉（既有已知行为）。
  这一组屏的 401 已补成「统一回登录页」。**切换用户是「先验证、再切换」**：登录失败留在
  46/16，旧连接与档案不动；登录成功才 `openStore`，切到普通 User 会吊销上一个账号的管理面。
  **27–36 已真机走通**切换用户失败保留、建成员、普通成员权限文案、备份/主机参数、
  语言弹窗；改名改密、导入导出、Key 保存仍待走。
  **远程 HTTPS 也已实测**：tailnet 域名证书（系统信任）、HTTP/2、登录/设置/写 Key/流式/会话全通，
  非回环明文被网络安全策略拦掉（清单见产品文档 §7）。
  已定但**未实现**：流式淡入、语音波形
  （上传前图片缩放、TTS AudioFocus、发送后揭示/回到底部、i18n 已补；正文已按 Markdown 排版、代码块已高亮、
  公式与 Mermaid 已出图，整条消息仍不做位图）。
  **3a-1 继续用原生 Material3，37 只保留交互（2026-12-01）**：37 这轮把「功能」和「视觉」
  混在一起做，现在只留功能——按钮都在，但一律用 Material3 默认组件，不套设计稿。
  保留的交互：思考展开/收起（5 行窗口已做；顶边渐隐/竖向双箭头仍留 3a-2）、
  复制、朗读（服务端 TTS，同一条再点停）、重新生成、继续生成、
  分支上一个/下一个（多版本才出现）、附件选择（SAF）与待发附件的上传中/失败重试/移除
  （**2026-12-02 起：待发附件显示在输入框内部、文字上方**，形态与消息里的附件一致——图片缩略图、
  文件卡片，每条右上角多一个 × 取消；上传中/失败用覆盖层与小字表示，失败可点覆盖层/小按钮重试）、
  深度思考/智能搜索开关（写服务端 `preferences`）、发送/停止、失败提示、停止提示。
  **已发送附件的显示（2026-12-02 接上，2026-12-02 真机验收通过）**：用户消息里的图片按 60×54 缩略图画在
  气泡**上方**，点开是全屏大图（黑底/等比/「关闭」；**双指缩放 1–5x、放大后拖动、双击回 1x**，
  平移边界用纯函数 `clampViewerOffset` 钳住。`AttachmentImages.kt`；解码走
  `displayImageSampleSize` 采样 + 按字节数封顶的 LruCache，原件优先取本地、导入的历史再问服务端）；
  非图片画**文件卡片（150×54，图标块 + 文件名/大小两行）**，和图片**一起排在气泡上方的一行**、
  所有卡等高、整行贴右，不可点击、没有 ×（没有预览/下载动作）；图片 60×54，点开全屏大图。
  待发附件复用同一套卡形、小一号：在**输入框边框内部、文字上方**（图片 72×64、文件卡 178×64），
  每个右上角灰色实心圆 ×（取消上传/移除）；输入框因此从 `OutlinedTextField` 换成
  「自绘边框容器 + `BasicTextField`」——M3 装饰槽塞不下文字上方的一排预览。
  **附件的位置/尺寸/卡形以 `docs/android/mockups/` 为准（2026-12-02 定稿）**：已发送附件全部在
  气泡上方一行；实现见 `AttachmentRows.kt`（`UserAttachmentRow`/`DraftAttachmentPreviews`）
  与 `AttachmentImages.kt`（解码/大图）。
  **抽屉手势（2026-12-02，改跟手）**：11/37/12 横向拖动连续跟手（进度 0–1），松手按速度/25% 阈值吸附；
  不从屏幕左缘判定（左缘留给系统返回），手势挂在 11/37/12 的聊天宿主上，
  输入框选词与列表竖向滚动不受影响。
  **其余视觉未做**：稿子的配色/字体/间距、手抄图标、气泡形状、输入卡外形、
  思考窗口顶边渐隐/竖向双箭头、等待三点动画、顶栏 66dp、来源条圆标等：
  按 2026-12-02 定的口径**一次性换装**（设计底座 → 45 屏一次换，不逐屏混装），
  附件这一组（位置/尺寸/卡形/×）已按稿实现、不再算视觉遗留；
  `ui/screens/chat/ChatIcons.kt`、`AttachmentCards.kt` 这类只为视觉服务的文件删掉。
  设计稿（47 张屏 + 37 的 13 张中间态稿，2026-12-02 统一过一轮并以它为准）仍然有效；
  `docs/android-render.md` §5.2 的判据保留为视觉阶段规范；稿件与实现冲突时以稿为准。
  这一阶段的验收原则是「每个按钮的交互必须先有测试」：UI 只把按钮接到已测试的状态层/播放器
  动作上，视觉之前先保证交互存在且可测。
  **40/41 语音输入与 12 抽屉会话操作（2026-12-02 接上，2026-12-02 真机验收通过）**：语音走服务端
  `POST /api/v1/speech/asr`（multipart WAV，16 kHz 单声道 16-bit，≤120s/8MiB，返回 `{text}`），
  `data/speech/VoiceRecorder` 用 AudioRecord 采集 + WAV 封装 + 上限自动收尾，识别结果追加到草稿；
  **手势挂在输入卡上而不是 40/41 屏上**（换屏会销毁组合，按住中的手势就丢了），40/41 只是
  `ChatScreen` 画的浮层；上滑 64dp 进取消区、滑回 32dp 恢复；`RECORD_AUDIO` 按需申请，
  退到后台直接放弃录音。**入口是空输入时长按输入框**（输入为空时盖一层透明手势层：点一下聚焦、
  按住够长开始说话；有文字时长按留给系统选词，不再单独放麦克风按钮）。12 的会话行长按 →
  重命名/删除（重命名判据照 Web 的 trim 与非空；删除走 `removeSession`，删掉当前会话回 11，
  复用 `NewChat` 一条边）。
  **输入卡右侧只留两个按钮（2026-12-02）**：一个「+」（Lucide circle-plus，ISC，图在
  `res/drawable/ic_add_circle.xml`，点开拍照/相册/文件三个来源）与发送/停止；原来的
  「语音」「附件」两个按钮已删。三来源：拍照 = `TakePicture` + `FileProvider`（cacheDir 临时文件，
  读完即删，manifest 不声明 CAMERA）、相册 = `PickMultipleVisualMedia`（无存储权限）、
  文件 = 原 SAF；上限取状态层 `MAX_DRAFT_FILES`（50），校验仍只在 `addDraftFiles`。
  来源是**输入卡下方内联的一块**（不是弹窗）：展开时「+」变成「×」、再点收起，选完来源自动收起；
  3a-1 用三个 M3 默认按钮排成一行，瓷砖视觉留 3a-2。
  **顶栏静音 = 全局自动朗诵开关（2026-12-02 接上，2026-12-02 真机验收通过）**：开关开着时新回复定稿后自动朗读，
  切到静音立即停声；手动点某条的「朗读」是一次性的、不改开关（播完/下一条提问后还是原来的状态）。
  刚打开会话不重播历史，正在生成的等定稿那次再判断（`ChatScreen` 里 `AutoReadTracker`，纯判定有单测）；
  状态落设备 SharedPreferences（默认静音，换服务器/账号、Activity 重建都不复位，不写服务端
  `preferences`，免得被 Web 整包保存抹掉）；静音只关 App 自己出声；手动朗读是一次性、不改开关。
  顶栏图标 Lucide volume-2 / volume-x（ISC，`res/drawable/ic_volume_up.xml`、`ic_volume_off.xml`）。
  **删会话清本地原件（2026-12-02）**：删除会话后清掉 App 私有目录 `files/attachments` 里它独占的原件
  （详情不在缓存时先 GET 补读再按「其它会话/草稿/未上传原件仍引用」判定；服务端那份由服务端清），
  清空/导入历史整目录清空（`LocalFiles.clear`）；本地原件只是补传缓存，丢了最多退化成从服务端重下。
  **下一步**：功能批次（含发送后揭示、下箭头、静音/自动朗诵、删会话清原件、角标单条来源、
  消息附件缩略图/大图/文件卡片、右滑抽屉、大图缩放、抽屉内横滑返回、输入框内待发附件预览）
  已提交并推送；设计稿统一（13 张中间态）与附件按稿实现（全部在气泡上方一行、卡形/尺寸对齐）
  已提交并推送、2026-12-02 真机验收通过；
  当前 564 条 JVM 单测 + `assembleDebug` 通过。详细 TODO 见 `docs/android-product.md` §12；
  **2026-12-02 起 3a-2 视觉开工**：A 设计底座 + 聊天组（11/37/38/39/40/41/42/43 + 12）已实现；
  连接/管理/设置/许可四组已换装，**2026-12-05 又按稿逐屏复核了一轮**（02 首次态、错误行位置、
  设置页脚随内容滚动、无分隔线、步骤卡、按钮胶囊/描边等，见 `docs/android-visual.md` §7）。
  四组仍待真机验收；复刻判据/组件 API/并行写权见 `docs/android-visual.md`。
  视觉阶段补来源条圆标、思考窗口顶边渐隐/竖向双箭头、等待三点、流式淡入、语音波形。
  发布流水线已接（2026-12-05）：release 签名、versionCode、Android CI、R8；升级迁移仍待
  （P1.5 之前的旧档案不兼容）。
  引用角标可点、TTS AudioFocus、发送后揭示/下箭头、i18n、图片缩放已补，真机已验。
  切到远程时停掉本机 `serve` 已由 `Effect.CloseLocal` 接上（停 serve → 关 ipc → 关连接），2026-12-01 真机复验通过。
  状态层照搬 `src/` 语义，不改 `src/`，保上游可合并。
  静态界面示意 47 张 + 37 的 13 张中间态稿（`docs/android/mockups/`），聊天这一组（37–43）已定稿：
  有消息主界面、长按菜单、文本选中、按住说话（录音/上滑取消）、来源卡、站内浏览。
- 打包：`electron-builder.yml` 出 Linux/macOS 便携 zip（`chat-deepseek-<ver>-linux-amd64.zip`、
  `...-macos-arm64.zip`）和 Windows 只含单文件 NSIS setup 的 zip（`...-windows-amd64.zip`）；
  Go 二进制（也是 CLI）随包放在 `resources/bin/`；Linux 另发纯服务端 `...-linux-server-amd64.zip`。
  **只有 Linux 本机验证过**，macOS/Windows 与自动更新未验证。

细节文档：

- `docs/architecture.md`：分层、数据模型、API、CLI 契约、核心流程、v1 设计、高风险点、上游同步。
- `docs/ipc.md`：本地控制面契约（信封、错误码、方法表、事件、与 `/api/v1` 的分工）。
- `docs/android-product.md`：Android 产品形态（服务器与账号模型、通道分工、认证与首次使用、
  服务生命周期、界面结构、工程形态、明确不做、待定项）。
- `docs/android-render.md`：Android 聊天渲染（分档、七条决定、流式呈现、数学与 Mermaid 管线、
  与 `src/` 的行为对齐表、风险）。
- `docs/desktop-visual.md`：桌面端视觉规范（层次、判据、尺寸、日志区）与核对方法。
- `docs/operations.md`：门禁命令、手动冒烟与验收清单、发布流水线、版本规则、环境限制、历史决策。
- `desktop/README.md`：Electron 骨架、`ipc` 桥、平台差异与已知限制。
- `README.md`：用户安装、运行、数据说明。
