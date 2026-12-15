# AGENTS.md

> 本文件每次会话都会注入，只放「每个 agent 必须先知道的事」。
> 细节按需读 `docs/`，不要往这里堆实现细节、验收记录和试错过程。

## 1. 项目

- `chat-deepseek`：**Go 自托管服务端 + React Web 客户端**，服务端保存账户、会话、附件、设置和 API Key；浏览器不保存聊天或 Key，也不用 localStorage/IndexedDB。
- 能力：账户、多会话与消息分支、流式回复、深度思考、联网搜索、附件、Markdown/代码高亮/KaTeX/Mermaid、中英双语、明暗主题、移动端、语音、历史导入导出。
- 技术栈：React 18.3、TypeScript 7（strict）、rspack 2、zustand；Go 1.27+、SQLite（`modernc.org/sqlite`）、Argon2id、AES-GCM；Android 用 Kotlin 2.0.21 + Compose（Material3）、Hilt。
- 运行：Node 22.12+、pnpm、Go 1.27+；前端 dev 8090，Go dev 8091。GNU/Linux 为主，也发布 Windows/macOS。
- 版本 `0.1.7-official0.1.4`，MIT。部署为便携二进制（`go:embed` 内嵌 Web UI）+ 同级 `data/`，只走 HTTP。
- 桌面端 `desktop/` 是 Electron 应用，经本机 `ipc` 管服务；浏览器仍只走 `/api/v1`。Linux 上桌面端配置只留 `~/.config/chat-deepseek/desktop.json`（首次启动未改设置时退出后不留空目录），单实例锁/GPU 标记与 Chromium 缓存都在 `~/.cache/chat-deepseek`，数据 `~/.local/share/chat-deepseek/data`；Windows 数据在 `%LOCALAPPDATA%\chat-deepseek\data`。旧 Linux `.config/.../data` 与旧 Windows `%APPDATA%\...\data` 首次启动自动迁移（已装 unit/WAL/跨文件系统时保留旧目录）。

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
src/                     React 前端：app/ 外壳主题、components/ 组件、services/ api+chat、i18n/
desktop/                 Electron 桌面端（主进程 + 渲染层，经 `ipc` 管服务）
android/                 原生 Kotlin + Compose 客户端（本机 ipc + `/api/v1`）
cmd/chat-deepseek/       CLI 入口
internal/                config/database/account/auth/secret/settings/chat/filestore/backup/service/deepseek/server/webui/cli
docs/                    架构、Android、桌面端、运维细节（见 §8）
```

- `README.md` 是唯一用户文档（中文）；不要再加英文版。
- 聊天历史格式细节在 `src/services/chat/history/README.md`。
- 代码风格由 oxfmt 决定（单引号、无分号、es5 尾逗号、100 列、2 空格）；Go 遵循 `gofmt`。
- `src` 约 21k 行；核心状态在 `services/chat/store.ts`。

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
- **`.android/`**：本机 Android release/debug 签名 keystore（已 gitignore，`debug.keystore` 缺失时 Gradle 自动生成），**绝对不能删除或覆盖**，也不要提交；删了 release APK 就再也签不出同一份。

## 5. 开发与验证

```sh
pnpm type && pnpm lint && pnpm build
go test ./... && go vet ./...
```

- 前端开发：先 `go run ./cmd/chat-deepseek serve --data-dir ./data-dev --listen 127.0.0.1:8091 --no-browser`，再 `pnpm dev`（8090 代理 `/api`）。
- 前端没有自动化测试；Go 有。新增前端测试框架前先问。
- 手动冒烟、CLI/桌面端验收、Android 构建、发布流水线、环境限制见 `docs/operations.md`，按改动范围挑条目。
- 旧代码里的 `TODO`/`FIXME` 视为噪音，新代码不要留。
- 临时文件（截图、日志、一次性输出、构建/测试缓存、本机脚本产物）只放 `.cache/` 或 `.tmp/` 的子目录（均已 gitignore）；`.tmp/` 用完即删，`.cache/` 可留；不要在仓库根或其它目录散落临时文件。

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
- 交付前必须自己跑门禁，并独立核对测试 / diff，不能只信子 agent 的汇报。
- 注释与文档用中文，解释「为什么」；不要复述代码。
- 桌面端兼容性/迁移代码统一放 `desktop/main/migrations.ts`（函数式、幂等、失败不动源数据），不要混进 `paths.ts`/`data-dir.ts`/`backend.ts` 等正常主逻辑。
- 桌面端设置页 config 字段由 `desktop/renderer/pages/settings/config-fields.ts` 的版本表驱动；新增字段只加 Go 契约、`ConfigFieldKey` 和表项，不做可选判空。
- 不要为了通过检查而改测试断言；行为变了先改行为再改测试。

## 8. 当前状态与文档索引

当前：

- **服务端 / Web / 桌面端可用**：v1 服务端、`ipc` 控制面（`ipcVersion` 1）、桌面端四页已接真实 ipc；仅 Linux 本机打包验证过。
- **Android 原生客户端**：本机/远程双通道、数据层、文字/代码/数学/Mermaid 渲染、45 个路由界面、i18n 与视觉换装均已落地，仍待真机逐屏验收；发布流水线已接。
- 门禁：`pnpm type/lint/build`、`go test ./...`、`go vet ./...`、Android `testDebugUnitTest assembleDebug` 通过；前端无自动化测试。

细节文档：

- `docs/architecture.md`：分层、数据模型、API/CLI 契约、核心流程、v1 设计、高风险点与上游同步。
- `docs/ipc.md`：本地控制面契约（信封、错误码、方法、事件、版本策略、与 `/api/v1` 分工）。
- `docs/android-product.md`：Android 产品形态、通道分工、本机生命周期、§8.1 出口表、工程形态。
- `docs/android-render.md`：Android 聊天渲染（分档、七条决定、流式、数学/Mermaid、行为对齐）。
- `docs/android-visual.md`：Android 视觉判据、设计 token/组件、已知偏差。
- `docs/android/mockups/README.md`：Android 静态稿目录与截图方法。
- `docs/desktop-visual.md`：桌面端视觉规范与核对方法。
- `docs/operations.md`：门禁、验收、发布流水线、版本规则、环境限制、历史决策。
- `desktop/README.md`：Electron 骨架、`window.host` 契约、平台差异与已知限制。
- `README.md`：用户安装、运行、CLI、备份、数据说明。
