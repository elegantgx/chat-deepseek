# chat-deepseek

基于 DeepSeek API 的自托管聊天应用：Go 服务端 + React Web 客户端。账户、会话、附件、设置和 API Key
都保存在服务器上，浏览器只保留登录 Cookie 和内存中的 CSRF token。

本项目是 [deepseek-ai/chat-demo](https://github.com/deepseek-ai/chat-demo) 的 fork，当前版本
`0.1.7-official0.1.4`，代码基线为上游 `v0.1.4`。变更记录见 [CHANGELOG.md](CHANGELOG.md)。

## 下载与安装

发布页同时提供 Linux 服务端（headless，用浏览器访问）和 Electron 桌面端（便携 zip，解压即用）；
macOS/Windows 只发桌面端。

### Linux

- **服务端**：下载 `chat-deepseek-<版本>-linux-server-amd64.zip`，解压后运行 `./chat-deepseek`。
  首次启动会引导创建 Owner，之后在浏览器打开 `http://127.0.0.1:8090`。
- **桌面端**：下载 `chat-deepseek-<版本>-linux-amd64.zip`，解压后运行 `chat-deepseek`，不需要安装。
  桌面端自带 Go 后端（`resources/bin/chat-deepseek`）。Linux 上按 XDG 分行存放：
  配置 `~/.config/chat-deepseek`（只有 `desktop.json`，未改过设置时退出后不会留下空目录）、缓存 `~/.cache/chat-deepseek`
  （Chromium 运行期状态、单实例锁与 GPU 标记都在这里）、数据 `~/.local/share/chat-deepseek/data`；macOS 数据在 `~/Library/Application Support/chat-deepseek/data`
  （Application Support 本来就是数据目录，不迁移），Windows 在 `%LOCALAPPDATA%\chat-deepseek\data`。
  旧 Linux 的 `~/.config/chat-deepseek/data` 与旧 Windows 的 `%APPDATA%\chat-deepseek\data` 会在首次启动时
  自动迁移（已装 systemd unit、存在 WAL、跨文件系统或显式指定目录时保留旧目录）。
- 桌面端「设置」页可修改监听地址、公网地址（`public_url`，HTTPS 反向代理时用于 Secure Cookie）、API 地址、备份目录与数据目录；公网地址留空表示不启用。
- systemd 是**可选的高级功能**：不安装也能用前台进程、tmux、nohup 或其它 supervisor；
  需要开机自启时再执行 `./chat-deepseek service install --enable`，详见[常驻运行](#常驻运行)。

### macOS

桌面端 `chat-deepseek-<版本>-macos-arm64.zip`，解压后把 `Deepchat.app` 拖进「应用程序」。
当前**未签名、未公证**：首次打开请在 Finder 里右键应用 →「打开」再确认，或先执行
`xattr -cr /Applications/Deepchat.app`。只提供 arm64。

### Windows

桌面端 `chat-deepseek-<版本>-windows-amd64.zip`，解压后双击里面的 `setup.exe` 安装，可选择安装目录
并创建开始菜单/桌面快捷方式（安装后的名称为 `Deepchat`）。未签名，SmartScreen 提示时点「更多信息 → 仍要运行」。

桌面端和浏览器访问的是同一套本机服务：桌面端在后台启动 `chat-deepseek ipc` 并只监听回环，
聊天界面在桌面窗口里；服务端压缩包适合服务器、NAS 或只用浏览器的场景。首次打开桌面端时数据目录里
还没有账户：服务页的「启动服务」会变成「新建用户」，点进去创建第一个用户即可，创建后自动登录。

## 从源码运行

需要 Node.js 22.12+、pnpm、Go 1.27+。先构建前端并把产物嵌入二进制：

```sh
pnpm install
pnpm build
CGO_ENABLED=0 go build -o chat-deepseek ./cmd/chat-deepseek

./chat-deepseek setup --username owner
./chat-deepseek serve
```

也可以直接运行 `./chat-deepseek`：没有数据目录时先进入 setup，之后启动服务并打开浏览器。
默认监听 `127.0.0.1:8090`，在页面登录后到「系统设置 → 数据管理」填写 DeepSeek API Key。

常用参数：

```text
--data-dir <dir>       数据目录，默认是二进制同级的 data/
--listen <addr>        监听地址，默认 127.0.0.1:8090
--public-url <url>     对外访问地址（HTTPS 反代时用于 Secure Cookie）
--api-origin <url>     DeepSeek API 地址，默认 https://api.deepseek.com
--no-browser           启动时不自动打开浏览器
--backup-dir <dir>     备份地址，默认读 config.json 的 backup_dir 或 data/backups（backup）
--output <file>        备份输出文件路径（backup，覆盖默认文件名）
--yes                  跳过恢复确认（backup restore）
--username <name>      登录账户名（login）
--password-stdin       从标准输入读取密码（setup / login / user add / user reset-password）
```

服务面向自托管使用，默认只监听本机。需要局域网或公网访问时改成 `--listen 0.0.0.0:8090`
（或 `config set listen`），并建议放在 HTTPS 反向代理后面。当前不提供 Docker 镜像或 Web 管理页；
Linux 可以用 `service` 交给 systemd，其他情况用用户自己的 supervisor、tmux 或 nohup。

## 命令行

| 命令 | 作用 |
| --- | --- |
| `setup` | 创建第一个 `Owner`，只能执行一次 |
| `serve` | 前台启动服务（会话模式），`Ctrl+C` 停止 |
| `info` | 输出版本、路径、配置和 systemd 状态（固定 `key=value`） |
| `config set` | 修改 `config.json`：`listen`、`public_url`、`api_origin`、`backup_dir` |
| `service ...` | Linux systemd 托管：`install` / `uninstall` / `start` / `stop` / `restart` / `status` |
| `login` / `logout` / `whoami` | CLI 管理登录，按终端隔离，固定 15 分钟过期 |
| `user ...` | 创建、禁用、授组、重置密码、删除账户 |
| `backup ...` | 备份、列出备份、恢复备份 |
| `version` | 版本信息 |

- `info`、`config set`、`service` 不需要应用登录；`service install` 仍要求数据目录已初始化。`info` 只读，不会创建数据库、`config.json` 或 WAL 文件。
- `config set` 只修改指定字段，保留 `config.json` 里的其他字段，文件仍是 `0600`。修改 `listen`、`public_url`、`api_origin` 后需重启 `serve`，`backup_dir` 下次备份时生效。
- 退出码：`0` 成功、`1` 运行错误、`2` 用法错误、`3` 未登录或登录过期、`4` 权限不足。
- `user list`、`whoami`、`backup list`、`info`、`service status` 的文本列是稳定契约；脚本依赖这些格式，改动要同步使用方。

## 命令行登录

`user ...` 和 `backup ...` 需要先登录。登录态按 shell 隔离：每个终端各自 `login`，互不覆盖；
固定 15 分钟后过期，不随命令续期。

```sh
./chat-deepseek login --username owner
./chat-deepseek whoami
./chat-deepseek logout
```

- 只有 `Admin` / `Owner` 能登录；普通 `User` 没有 CLI 管理权限。
- `logout` 只退出当前终端；未登录或过期退出码 `3`，权限不足 `4`。
- 登录态不写进 `data/`：Linux 在 `$XDG_RUNTIME_DIR/chat-deepseek/sessions/`（tmpfs），
  macOS 在 `$TMPDIR/chat-deepseek/sessions/`，Windows 在 `%LOCALAPPDATA%\chat-deepseek\run\sessions\`；
  数据库只保存 token 的 SHA-256。
- 非交互场景用 `--password-stdin`，密码不会出现在命令行参数里。

权限：`setup`/`serve`/`version` 不需要登录；`user list`、创建/管理普通 User 需要 Admin 或 Owner；
`user grant`/`user revoke`、操作 Admin/Owner、`backup` 创建/列表/恢复需要 Owner。
能登录服务器的人本来就能直接读写 `chat.db` 和 `master.key`，所以 CLI 登录不是防入侵边界，
而是管理规范：让授权、归属和危险操作有据可查。空数据目录上的首次 `backup restore` 是引导路径，
不需要登录；已有实例上恢复必须由 Owner 执行。

## 账户

账户和组管理只通过服务端 CLI 完成，没有公开注册。

```sh
./chat-deepseek login --username owner
./chat-deepseek user add --group Admin --password-stdin alice
./chat-deepseek user list
./chat-deepseek user groups bob
./chat-deepseek user grant bob Admin
./chat-deepseek user revoke bob Admin
./chat-deepseek user disable alice
./chat-deepseek user enable alice
./chat-deepseek user reset-password --password-stdin alice
./chat-deepseek user delete --yes alice
```

`Admin` 可以创建普通 `User`、禁用/启用/重置/删除普通 `User`，但不能指定组，也不能操作 `Admin`、`Owner`；
授组和操作 `Admin`/`Owner` 需要 `Owner`。组只有 `User`、`Admin`、`Owner`；所有账户默认属于 `User`，
`Admin`/`Owner` 是附加组，能力取并集；不能移除、禁用或删除最后一名活动 `Owner`。
用户名可以是 1-64 个 ASCII 字母、数字或 `. _ -`。登录后可在「系统设置 → 账户管理」修改自己的
用户名、密码和头像，保存后立即生效，不需要刷新页面。

## 数据

默认数据目录与二进制同级：

```text
data/
  config.json          # 监听地址、Public URL、API 地址、备份地址
  chat.db              # SQLite（账户、会话、附件元数据、设置）
  master.key           # API Key 加密主密钥（0600）
  files/<user_id>/     # 附件原件
  backups/             # backup 命令生成的 ZIP
```

会话按 `version` 乐观锁保存，删除会话会同时清理只属于它的附件；附件按用户隔离。API Key 用
AES-256-GCM 加密后写入 SQLite，`master.key` 单独保存，接口只返回是否已配置。浏览器不使用
localStorage 或 IndexedDB，登录状态是 HttpOnly Cookie，CSRF token 只保存在当前页面内存中。

## 备份

备份前先停止服务。`backup` 会检查数据目录里是否存在 `chat.db-wal` 或 `chat.db-shm`，任一存在就拒绝
备份或恢复（通常说明服务仍在运行）。备份地址按 `--backup-dir` > `config.json` 的 `backup_dir` >
`data/backups/` 解析，`backup`、`backup list`、`backup restore` 使用同一套规则；可以用
`config set backup_dir /path/to/backups` 设为长期默认，`config set backup_dir ""` 清除；
备份地址不能是数据目录本身。

```sh
# 没设置 backup_dir 时写到 data/backups/chat-deepseek-<时间>.zip
./chat-deepseek backup

# 改备份地址 / 指定单个输出文件
./chat-deepseek backup --backup-dir /path/to/backups
./chat-deepseek backup --output /path/to/chat-deepseek-backup.zip

# 列出备份：NAME、SIZE、TIME
./chat-deepseek backup list

# 恢复指定的备份
./chat-deepseek backup restore --yes chat-deepseek-20261123-120220.zip
```

ZIP 内容相对于数据目录：`config.json`、`chat.db`、`master.key`、`files/`，不会把 `backups/` 或自定义
备份目录打进去。恢复会用备份覆盖这四项，备份里没有的项会被删除（回到备份时的状态），但保留 `backups/`；
交互式终端会要求输入 `yes` 确认，脚本用 `--yes`；恢复完成后需要重新启动服务。`config.json` 也会
恢复到备份时的值，换机器或原路径不存在时，恢复后需要重新 `config set backup_dir`（或每次加 `--backup-dir`）。

## 常驻运行

默认的 `serve` 是前台进程，按 `Ctrl+C` 或收到 `SIGTERM` 退出；适合 SSH 会话、tmux、nohup 或自建 supervisor。
Linux 使用 systemd 时，可以用 `service` 生成 unit：

```sh
# 用户级（当前用户，不需要 root）
./chat-deepseek service install --enable
./chat-deepseek service start

# 让用户服务在注销后继续运行
loginctl enable-linger "$USER"

# 系统级：需要 root，并显式指定运行用户和数据目录
sudo ./chat-deepseek service install --system --run-as chat --data-dir /srv/chat-deepseek/data --enable
sudo ./chat-deepseek service start --system
```

- `install` 只写 unit 并 `daemon-reload`，不会启动；`--enable`/`--disable` 切换开机自启，重复安装需要 `--force`，`service --help` 列出全部子命令。
- 用户级 unit 在 `~/.config/systemd/user/chat-deepseek.service`（`WantedBy=default.target`），没开 linger 时注销会停止服务，CLI 只提示不自动执行 `loginctl`；系统级 unit 在 `/etc/systemd/system/`（`WantedBy=multi-user.target`），需要 root 且显式给 `--run-as` 与 `--data-dir`，服务不会以 root 运行。
- `service stop`/`restart`/`status`/`uninstall` 都支持 `--system`；`uninstall` 停止、取消自启并删除 unit，不删数据。日志交给 journald：`journalctl --user -u chat-deepseek` 或 `sudo journalctl -u chat-deepseek`。
- 只有 Linux + systemd 支持 `service`。Windows 用任务计划程序或 NSSM、macOS 用 LaunchAgent、没有 systemd 的 Linux 用 tmux/nohup/NAS 任务计划。同一个数据目录同时只能有一个服务实例；`serve` 的监听地址来自 `config.json`，unit 里不写 `--listen`，用户级与系统级 unit 不要同时启动（会争抢同一端口）。

## 功能

- 多会话、自动标题、重命名与删除；编辑提问、重新生成、切换消息分支；流式回答、深度思考、智能搜索、链接阅读与来源引用，支持停止和符合条件的继续生成。
- 新回答在生成结束时记录本轮 token 消耗与费用估算；面板同时显示整个会话的累计估算（含全部版本，任一回答缺少已存费用时累计留空）。费用按服务端内嵌的官方价目快照计算，固定人民币；旧消息不补算费用。
- 附件上传（粘贴/拖拽）、语音输入与回复朗读；Markdown、代码高亮、KaTeX 公式与 Mermaid 图表。
- 简体中文与英文、亮暗主题、移动端布局、位置设置、历史导入导出（导入在服务端原子替换，失败不留半套数据）。
- 服务端账户登录、CSRF 防护、登录限流；每个用户独立会话、附件、设置和 API Key，可修改自己的用户名、密码和头像。系统设置沿用官方左右分栏布局：通用设置、账户管理、数据管理、关于。

## 开发

前端开发服务器在 8090，Go 服务在 8091，`/api` 由 rspack 代理到 Go：

```sh
# 终端 1
go run ./cmd/chat-deepseek serve --data-dir ./data-dev --listen 127.0.0.1:8091 --no-browser

# 终端 2
pnpm dev
```

打开 http://localhost:8090 ，修改前端后热更新；修改 Go 后重启服务。生产构建用 `pnpm build`：
构建到 `dist/` 后复制到 `internal/webui/dist/`，再由 `go:embed` 嵌进二进制。

| 命令 | 用途 |
| --- | --- |
| `pnpm dev` | 启动前端开发服务器 |
| `pnpm build` | 构建前端并复制到 Go 嵌入目录 |
| `pnpm type` | TypeScript 类型检查 |
| `pnpm lint` | oxlint 检查 |
| `pnpm format` | oxfmt 格式化 |
| `go test ./...` | Go 单元/接口测试 |
| `go vet ./...` | Go 静态检查 |
| `pnpm desktop:build` | 编译 Electron 主进程与渲染层 |
| `pnpm desktop:backend` | 构建随桌面端分发的 Go 后端 |

```text
cmd/chat-deepseek/    Go CLI 入口
internal/             Go 服务端（config/database/account/auth/settings/chat/filestore/backup/deepseek/server/cli/webui 等）
src/                  React 客户端（app/ 外壳、components/ 组件、i18n/ 文案、services/ API 与状态、utils/）
desktop/              Electron 桌面端（构建、打包与路径/迁移见 desktop/README.md）
android/              原生 Android 客户端（Kotlin + Compose）
```

聊天使用 `deepseek-flash`，通过服务端代理 Anthropic 兼容的 Messages / Files API；语音通过服务端
代理 ASR / TTS。请求中的搜索、链接阅读、标题和 `latest_reminder` 扩展保持不变。

## 与上游的差异

- 从静态前端改为 Go 服务端 + Web 客户端；`file://` 直接打开不再受支持，必须通过服务端访问。账户、会话、附件、设置和 API Key 移到服务端，不再使用浏览器本地存储。
- 增加 CLI 账户管理、登录/CSRF、服务端文件与 SSE 代理；新增 Electron 桌面端（`desktop/`，Windows/macOS/Linux 安装包），经本机 `ipc` 管理服务，浏览器仍只走 `/api/v1`。
- 界面品牌改为 `Deepseek`，字标使用 DM Sans；侧边栏与登录页使用 DeepSeek 鲸鱼标志，登录页跟随明暗主题（来源与商标说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）。
- `main` 只镜像上游，日常改造在 `feature/*` 分支进行；分支、版本与协作约定见 [AGENTS.md](AGENTS.md)。

## 许可证

[MIT](LICENSE)。构建会把许可证复制到产物，分发时请一并保留；第三方依赖遵循各自的许可证，
界面鲸鱼标志的来源与商标说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
