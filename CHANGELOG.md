# Changelog

只记录本分支相对 [chat-demo](https://github.com/deepseek-ai/chat-demo) 的变化；上游已有的聊天界面功能不重复。

## 0.1.7-official0.1.4 - 2026-12-15

本版新增回答费用估算与持久化、桌面端主进程/渲染层重构，并更新 Windows/macOS 发布图标。

### 服务端 / Web

- 新增只读价目接口 `GET /api/v1/pricing`，由服务端返回内嵌价目快照（模型与别名、上下文窗口、峰谷时段、节假日）；Web 启动时加载价目，价格不在客户端硬编码。
- 新回答在流收尾按最近一次 `usage` 计算一次费用并写入消息 JSON 的 `cost` 字段，随会话保存；价目未加载、模型无法解析或算不出费用时不写。旧消息没有 `cost` 不补算、不显示入口；会话累计只汇总已存费用，任一回答版本缺失则整体留空，没有回答时也为空。
- Web 回复操作行新增费用入口（数据库图标），点击打开本轮费用浮层：显示人民币预估金额、峰谷时段、输入/输出单价与用量明细、上下文占比和会话累计；展示只读已存费用，不在打开面板时重算。

### Android

- 新增回答费用入口与底部抽屉：本轮费用、峰谷文案、单价/用量/金额明细、上下文百分比与会话累计。回复收尾时按服务端价目快照计算并随会话落库；旧消息缺少 `cost` 时不显示入口、不补算。
- 费用入口紧跟朗读按钮，重新生成仍靠右。
- APK 资产名统一为 `chat-deepseek-v<version>-android-arm64.apk`，与其它平台一样带 `v` 前缀。

### 桌面端

- 存储按 XDG 分开：Linux 配置只留 `~/.config/chat-deepseek/desktop.json`，Chromium 会话缓存与崩溃转储改到 `~/.cache/chat-deepseek`，数据默认 `~/.local/share/chat-deepseek/data`，Windows 数据默认 `%LOCALAPPDATA%\chat-deepseek\data`；首次启动在安全条件满足时自动迁移旧 `<userData>/data` 并清理旧缓存（已装 systemd unit、存在 WAL、跨文件系统或显式指定目录时保留旧目录；macOS 的 Application Support 不迁移）。
- 主进程拆成 `desktop/main/*`（路径、数据目录、GPU、后端、IPC、本地方法、窗口），渲染层按 host / 方法契约 / 服务状态 / 页面状态机拆分；页面调用由共享方法映射推导类型，不再手写字符串 + `as` 断言。
- 删除 `--smoke` 冒烟开关与 `mock-host` 浏览器替身；渲染层只在 Electron 里运行，浏览器只打开组件总览 `gallery.html`。
- 桌面端设置页新增「公网地址」（`public_url`）字段，IPC `config.get`/`config.set` 投影为 `publicUrl`；用于 HTTPS 反向代理时把登录 Cookie 标记为 Secure，留空表示不启用。
- 系统标题栏与安装后的名称改为 `Deepchat`（macOS `.app`、Windows 安装目录/快捷方式）；窗口内品牌仍是 `chat-deepseek`，发布 zip 名不变。
- 修复首次启动凭空创建 `~/.config/chat-deepseek`：配置目录仍用 `app.getPath('userData')` 获取，退出时清理空目录，Chromium 单实例锁、GPU 标记与缓存统一放进 `~/.cache/chat-deepseek`；`desktop.json` 仍留在原位置。
- 桌面端亮色主题压暗窗口材质、保留白色玻璃侧栏，导航选中改为 Apple 冷灰 systemFill；操作按钮统一为扁平填充（主按钮强调色、次按钮/危险次按钮共用中性填充、确认危险按钮红底），去掉按钮高光与内描边。
- Windows 与 macOS 发布包图标改用 `desktop/assets/icons/gnome/chat-deepseek.svg`（electron-builder 按平台转成 ico/icns）；Linux 仍用 `whale.png`。

## 0.1.6-official0.1.4 - 2026-12-10

本版修大归档导入 OOM、补 Android 编辑提问与失败重传入口，并做了一轮跨端代码与测试精简。

### 服务端

- `POST /api/v1/import` 改为逐会话 token 流式解析、单事务插入：几百 MiB 的归档不再把整包读进内存（240MiB 请求体实测峰值 RSS 746MiB → 59MiB），大批量导入不会再把 serve 进程打爆。错误码（未知键/重复键/空数组/非法会话/重复 ID）与原行为一致，补了 24MiB 流式请求与回滚用例。

### Android

- 历史导入改为逐会话落盘暂存 + 流式请求体 + 精确 `Content-Length`，不再把全部会话拼成一个大 JSON；解析前按 ZIP 目录预检单会话 16MB、整包 256MB 上限，转换后再按本地 JSON 复核；超限与 OOM 都走本地化提示，不再把 ART 分配失败原文贴到界面。
- 导出改为逐会话写进 App 私有 cache 的临时文件、再拷到用户选的位置：不再把全部会话与图片攒在内存、也不再拼一份完整的 ZIP 字节数组，大历史导出不会 OOM；成功只提示「导出成功」（用户可能改过文件名，不去回显），失败会删掉 SAF 已创建的空文档、不留 0B/半截文件；超出 ZIP32 上限给专门的「导出太大」提示，OOM 文案不再写成「导入失败」。
- 接通编辑提问（38 菜单把正文填回输入卡、发送走 `editMessage` 新建分支）与上传失败回复的「重试」（重新上传后接着生成）。
- 长按消息弹 38 菜单不再跳回列表底部（聊天页与所有浮层共用同一个组合宿主）；菜单改为在手指位置弹出并自动避让屏幕边缘。
- 精简数据/渲染/界面层死代码与未用资源、压缩注释；单测 73→66 文件、564→422 用例，保留状态机、归档安全、流式、加解密等关键行为钉。

### 桌面端 / 服务端工程

- Go/桌面端/Android 完成一轮等价精简：删死代码与未用资源、合并逐字重复实现、压缩冗余注释与单测；`.gitignore` 按子目录拆分，Android debug keystore 移入项目 `.android/`，构建产物不再散落仓库根。

## 0.1.5-official0.1.4 - 2026-12-05

本版新增原生 Android 客户端，并补齐桌面端与服务端的发布流水线。

### 桌面端

- 用 Electron 桌面端（`desktop/`）替换 PySide6 外壳：主进程只管窗口、单实例与请求转发，渲染层是独立设计系统的 React 页面。浏览器仍只走 `/api/v1`，桌面端走本机 `ipc`，两条通道不混用。
- `ipc` 控制面补全为可用版本：状态与能力投影、配置读写、备份增删列、服务启停/安装/卸载与日志事件流、登录态与账户管理。登录态沿用 CLI 会话文件但归属 ipc 进程，12 小时滑动续期。
- 服务页、账户页、备份页、设置页全部接真实 `ipc`；纯浏览器里由同一份契约的后端替身驱动，方便验收与截图，不另写 fixtures。
- 视觉定稿见 `docs/desktop-visual.md`：中性色阶、发丝线、语义色、亮暗两套主题；对话框改用独立表面色，不再借用玻璃底色。
- 移除 Wayland 下切 Ozone 平台的启动开关：`appendSwitch` 只影响子进程，会让 GPU 在混合平台上崩溃；无 GPU 环境退回软件合成。

### Android

- 新增原生 Kotlin + Compose 客户端（应用名 DeepChat，包名 `com.elegantgx.deepseek`，minSdk 26，仅 `arm64-v8a`）：本机服务或远程自建服务器二选一；本机由 App 拉起/停止 Go 服务，远程只登录和聊天。
- 聊天：多会话、消息分支、流式回复、停止/继续/重新生成、深度思考、智能搜索、来源角标与来源卡、站内浏览；正文支持 Markdown、代码高亮、KaTeX 公式与 Mermaid 图。
- 附件与语音：图片/文件选择、拍照、待发附件预览与取消、已发送图片缩略图/文件卡、全屏大图（双指缩放）；语音输入走服务端 ASR，回复支持朗读与全局自动朗诵开关。
- 数据：历史导入/导出/清空、草稿、附件补传、删除会话时清理本地原件。
- 设置与账号：用户名/密码/头像、API Key 校验后保存、语言/外观/字号；本机管理面支持账户、备份、主机参数与恢复。
- 体验：中英双语、明暗主题、来源条/来源卡显示真实站点图标、聊天顶边渐隐与消息间距调整、启动图标。

### 服务

- 不装 systemd 也能用：没有单元时由桌面端托管本地 `serve` 子进程，关掉应用即停止；systemd 用户单元降级为可选的「开机自启 + 脱离桌面端运行」。
- 安装单元改成对话框：开机自启、安装后立即启动各自可选；linger 状态与 `loginctl enable-linger` / `disable-linger` 命令就地展示并可复制，安装结果的 warnings 回到界面，不再写进终端。
- 服务页可直接「打开页面」，也可在启动成功后自动打开一次；监听为 `0.0.0.0` / `::` / 空 host 时回落本机回环。
- 设置页支持切换数据目录（写入 `desktop.json`，重启生效），并可只读查看 unit 安装状态与 linger；连接方式暂只支持本机回环，SSH 入口如实标注未实现。

### 打包与发布

- 桌面端用 electron-builder 打包：Linux/macOS 出便携 zip（`-linux-amd64` / `-macos-arm64`），Windows 出内含单文件 NSIS 安装包的 zip（`-windows-amd64.zip`），不再出 dmg/tar.gz；Go 后端（也是 CLI）随包放在 `resources/bin/`。
- 服务端只保留 Linux 的 headless ZIP（`-linux-server-amd64`，仅二进制与三份文档）；macOS/Windows 的纯服务端包并入桌面端包。
- 三条发布流水线去掉 PyInstaller/PySide6，改为「Web 构建 → Go 二进制 → 桌面端构建 → electron-builder → 发布」。
- 新增 Android 发布流水线：`.github/workflows/release-android.yml` 在 `Releases` 环境用 keystore 签名，出 `chat-deepseek-<version>-android-arm64.apk`；`versionName`/`versionCode` 从 `package.json` 计算，tag 必须为 `v<version>`。release 开 R8 与资源裁剪，Go 后端在 Android 构建中不再内嵌 Web UI（`libchatd.so` 约少 4.3MB）。

### 其它

- 移除 `gui/`（PySide6 外壳），桌面端由 `desktop/` 的 Electron 应用完全取代。

## 0.1.4-official0.1.4 - 2026-11-26

### 命令行

- 新增 `info`：只读输出固定 `key=value`（版本、路径、配置、初始化状态、systemd 状态），不创建数据库、`config.json` 或 WAL。
- 新增 `config set`：修改 `listen` / `public_url` / `api_origin` / `backup_dir`，保留 `config.json` 里的未知字段并原子写 `0600`；`backup_dir` 支持清空回默认。
- 新增 `service`：Linux systemd 托管，支持 user/system 两种范围（`install` / `uninstall` / `start` / `stop` / `restart` / `status`）。`install` 只生成 unit 并 `daemon-reload`，不启动；`--enable` / `--disable` 切换开机自启。`service --help` 列出全部子命令和 `--system` 说明。Windows/macOS 明确不支持，继续前台 `serve` 或平台 supervisor。
- `backup` / `backup list` / `backup restore` 统一按 `--backup-dir` > `config.json` 的 `backup_dir` > `data/backups` 解析备份地址。
- 退出码补齐用法错误 `2`；`info`、`config set`、`service` 不需要应用登录。

### 图形界面

- `config.gui.json` 升级到 v2（`version`、`connection`、`local{binary_dir,data_dir,username}`）；旧版顶层字段自动迁移，`backup_dir` 改由 `config set backup_dir` 写入 `config.json`。
- 设置页和服务状态改用 `info` / `config set`，GUI 不再直接读写 `data/config.json`；监听地址、Public URL、API 地址和备份地址保存后由 `serve` / `backup` 读取。
- Linux + systemd 增加服务卡片：显示服务安装位置（用户目录）、运行、开机自启和 linger 状态，支持启动、停止、重启、安装、更新和卸载；未安装时保留前台会话模式，关闭 GUI 不会停止 systemd 服务。
- 安装服务改为对话框，用下拉框选择用户目录或系统目录：用户目录直接安装；系统目录需要 root，GUI 不执行，只给出“安装命令”和“CLI 帮助”两条单行字段，各自带「复制」按钮，单行显示不下时中间省略，复制的是完整命令。用户目录可选开机自启和安装后立即启动；linger 行按当前状态给出 `enable-linger` 或 `disable-linger` 命令。更新服务用 `service install --force` 按当前配置重写 unit，并可在对话框里调整开机自启；更新后统一走 `service restart`，且显式写入 `--enable` 或 `--disable`，避免 GUI 缓存状态导致旧进程继续运行或开机自启状态不一致；更新、启动、停止、重启或卸载失败时先刷新状态再显示错误，不再静默无反馈。
- 安装/更新对话框沿用设置页的表单样式：不再展示不可修改的 unit、可执行文件和数据路径，只保留“安装位置”和命令；下拉框与 40px 字段同高，linger 和系统命令都用 secondary「复制」按钮。
- Windows/macOS 不支持 systemd，继续使用会话模式；常驻交给平台 supervisor。
- GUI 测试增加到 91 个，新增 v1→v2 迁移、`info` 解析、设置写 `config.json`、service 命令拼装和 fake systemd 服务流程验证。

## 0.1.3-official0.1.4 - 2026-11-25

### 上游同步

- 合并上游 `v0.1.4`：历史导入新增进度条，附件按会话随归档一起读取，ZIP 读取改为读窗口缓存与按需随机访问，并补上旧浏览器兼容。
- 导入进度按已处理会话数显示；关闭设置再打开仍能看到进行中的导入，关闭时会清理待确认状态。
- 导入时从图片原件识别 MIME 并回填到会话附件，上传后服务端能返回正确的 `Content-Type`。
- 版本号 `0.1.3-official0.1.4`，代码基线上游 `v0.1.4`。

## 0.1.2-official0.1.3 - 2026-11-25

### 命令行

- 新增 `login`、`logout`、`whoami`：登录态按 shell 隔离，固定 15 分钟过期；token 只放在用户运行时目录，数据库保存哈希。
- `user ...` 和 `backup ...` 现在需要登录并按组校验：`Admin` 管理普通 `User`，`Owner` 负责授组、操作 `Admin`/`Owner` 和备份恢复；未登录退出码 `3`，权限不足 `4`。
- 认证会话增加 `scope`（schema v5），浏览器 Cookie 与 CLI token 不能互相冒用。

### 管理界面

- GUI 适配 CLI 登录：未登录时账户区显示锁图标、备份区提示登录后查看；点登录、刷新、添加或备份会弹出登录框，密码仍只经 stdin 传给子进程。
- 账户操作按当前身份置灰：Admin 只能管理普通 User，不能授组或备份；Owner 可以授组、备份和操作 Admin/Owner；不能禁用或删除自己。
- 登录态绑定 GUI 进程，15 分钟过期，关闭窗口自动 `logout`；切换数据目录或恢复备份后需要重新登录。
- `config.gui.json` 记住上次登录的用户名，不保存密码。
- 修复暗色系统直接启动时被 Fusion 浅色调色板误判为亮色的问题：先读平台调色板，再切换 Fusion；GNOME 下额外读取 `gsettings` 的 `color-scheme` / `gtk-theme`，并用 `dconf watch` 跟随系统主题切换，不依赖 Qt 延迟上报的 `colorScheme`。

## 0.1.1-official0.1.3 - 2026-11-23

### 服务端

- 修复 Windows 上 `setup` 初始化时 SQLite 报 `invalid uri authority: C:` 的问题：数据库路径现在生成合法的 `file:///C:/...` URI，相对数据目录也会先解析成绝对路径。

## 0.1.0-official0.1.3 - 2026-11-23

首个自托管版本。

### 服务端

- 新增 Go 服务端并内嵌 Web UI；账户、会话、附件、设置和 API Key 全部保存在 `data/`，浏览器不再使用 localStorage/IndexedDB。
- 新增 `Owner` / `Admin` / `User` 组与账户管理；最后一名 Owner 受保护；Web 登录后可修改自己的用户名、密码、头像和 API Key。
- 密码使用 Argon2id；登录使用 HttpOnly Cookie、CSRF 和限流；API Key 使用 AES-GCM 加密，主密钥单独保存。
- 会话和附件按用户隔离，会话带版本锁；DeepSeek 请求由服务端代理，API Key 不下发浏览器。
- 新增 `setup`、`serve`、`user ...`、`backup ...` CLI；数据目录可整体搬移。

### 备份

- `backup` 生成数据目录 ZIP；`backup list` 按时间列出备份；`backup restore` 恢复 `config.json`、`chat.db`、`master.key` 和 `files/`。
- 支持自定义备份目录；服务运行中或存在 SQLite WAL/SHM 时拒绝备份或恢复。

### 管理界面

- 新增 Python/PySide6 管理界面，覆盖初始化、服务启停、账户管理、备份和命令输出；窗口使用系统原生标题栏。
- Windows 可执行文件和 macOS `.app` 使用鲸鱼应用图标；macOS 发布包改为只含一个 DMG。
- 启动时自动读取最近备份；备份记录可直接恢复；已知错误翻译成可操作提示，无法识别时才显示原始输出。
- GUI 设置持久化：二进制、数据、备份路径写入用户配置目录的 `config.gui.json`，监听地址、Public URL 和 API 地址写入数据目录的 `config.json`。

### 发布

- 提供 Linux/Windows ZIP 和 macOS DMG；Linux/Windows 根目录的 `src/` 为完整项目源码（内部保留前端 `src/src/`），macOS ZIP 只含 DMG。
- Linux 包不再附带 GUI 二进制，改为附带 `gui/` 源码，体积明显减小；Windows 仍附带预编译 GUI。
- macOS DMG 只有 `.app` 和 `/Applications` 链接；CLI、预配置的 `config.gui.json` 和文档都在 `.app` 内，数据目录默认在 `~/Library/Application Support/chat-deepseek/`。
- 三个平台各自通过 GitHub Actions 手动构建；在 tag 上运行会创建或更新 GitHub Release。

### 注意

- 从上游 chat-demo 升级时，浏览器里的旧 localStorage/IndexedDB 数据不会自动迁移；先在旧版导出历史 ZIP，再在新版导入。
- `file://` 静态页面不再支持，请通过 `chat-deepseek serve` 使用。
