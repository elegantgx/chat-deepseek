# 开发、验收与发布

> 门禁命令、手动冒烟、发布流水线、环境限制与历史决策。按改动范围挑条目验证，不要每次都跑整份清单。

## 1. 门禁命令

```sh
pnpm type     # tsc 严格类型检查
pnpm lint     # oxlint
pnpm build    # 构建前端并复制到 internal/webui/dist
pnpm format   # oxfmt 全仓库格式化（会改全仓库，只提交自己的文件）
go test ./... # Go 单元/接口测试
go vet ./...  # Go 静态检查
```

前端开发先起 Go（8091），再起 `pnpm dev`（8090 代理 `/api`）：

```sh
go run ./cmd/chat-deepseek serve --data-dir ./data-dev --listen 127.0.0.1:8091 --no-browser
pnpm dev
```

Android 门禁（`ANDROID_HOME` 指向本机 SDK；`GRADLE_USER_HOME` 必须可写，见 §6）：

```sh
cd android && ANDROID_HOME=<sdk> ANDROID_SDK_ROOT=<sdk> \
  GRADLE_USER_HOME=$PWD/../.cache/gradle gradle --offline testDebugUnitTest assembleDebug
```

## 2. 前端手动冒烟

按改动范围挑选：登录/退出与整页重载；设置项（Key/主题/语言/位置/思考与搜索）刷新后仍在；新建/发送/流式/停止/重新生成/编辑提问/切版本/继续生成；附件上传（拖放、粘贴、刷新后显示与下载）；思考/搜索开关、来源面板、站内链接、引用角标；移动端布局（<768px）与键盘弹出；历史导入导出、删除全部会话；`pnpm build` 后 `go build -o chat-deepseek ./cmd/chat-deepseek`，访问 `/` 能看到内嵌 UI。

## 3. CLI 与桌面端验收

### 3.1 备份

停服务后 `backup` 生成 ZIP，`backup list` 能看到，`restore --yes` 覆盖 `config.json`、`chat.db`、`master.key`、`files/`；服务运行或存在 `chat.db-wal`/`chat.db-shm` 时拒绝备份与恢复；`backup_dir` 优先级 `--backup-dir` > `config.json` > `data/backups`。

### 3.2 CLI 登录与权限

`setup` 后未登录执行 `user list` 退出 3；`login` 后 `whoami` / `user list` 正常；两个终端分别登录互不影响、`logout` 只退当前终端；Admin 授组、操作 Owner、备份创建/列表/恢复退出 4。

### 3.3 `info` / `config set` / `service`

- `info`：空目录 `initialized=false` 且不创建 `chat.db`/`config.json`/WAL；setup 后 `initialized=true`；配置值与 `--system` 的 `service_*` 正确。
- `config set`：四个 key 正常写入并提示生效时机；未知字段保留；文件 0600；非法值退出 2；`backup_dir` 清空回默认；损坏的 `config.json` 不被覆盖。
- `service`：用临时 `XDG_CONFIG_HOME` + fake `systemctl`/`loginctl`（临时 PATH）验证 unit 内容、未初始化拒绝安装、install 不启动、`--enable`/`--disable`、`--force`、linger 提示、status 解析、不支持平台行为；**不要真的写 `~/.config/systemd/user` 或 `/etc/systemd/system`。**

### 3.4 Electron 桌面端

- 开发态先 `pnpm desktop:build`，再在桌面会话里 `./node_modules/.bin/electron desktop/dist/main.js`；打包态解压 `release/desktop/chat-deepseek-*-linux-amd64.zip` 后直接运行。窗口是可见的，验收时不要同时开两个实例。
- 路径：`~/.config/chat-deepseek` 只放 `desktop.json`，首次启动未改设置时退出后不应留下该目录；Chromium 缓存、存储、崩溃转储、单实例锁与 GPU 标记都在 `~/.cache/chat-deepseek`；数据（`chat.db`、`master.key`、`files/`、`backups/`）在 `~/.local/share/chat-deepseek/data`；Windows 对应 `%LOCALAPPDATA%\chat-deepseek\data`，macOS 在 `~/Library/Application Support/chat-deepseek/data`。用隔离的 `XDG_CONFIG_HOME`/`XDG_CACHE_HOME`/`XDG_DATA_HOME` 启动可以验这三条而不污染真实目录。
- 数据迁移：把旧数据放在 `~/.config/chat-deepseek/data`（Windows 为 `%APPDATA%\chat-deepseek\data`）且**没有**已安装 unit、没有 `chat.db-wal`/`-shm`、与目标同文件系统时，首次启动应 rename 到新 data 目录，旧目录消失；有 unit、有 WAL、跨文件系统或 `CHAT_DEEPSEEK_DATA_DIR`/`desktop.json` 显式指定时保留旧目录，stderr 出现「保留旧数据目录」。
- 功能：空数据目录首次打开时服务页主操作变「新建用户」+ 警告条，进账户页创建 Owner 后自动登录，随后能启动服务；服务页日志事件、备份页创建/恢复禁用、设置页改配置与数据目录（重启生效）各走一遍；`desktop.openUrl` 对 `file://` 必须返回 `bad_request`。
- 打包态确认日志里有 `[backend] 已启动 …/resources/bin/chat-deepseek ipc`，说明 `extraResources` 与路径解析正确。

## 4. 发布流水线

- `.github/workflows/release-{linux,windows,macos,android}.yml` 只接受手动触发，push/tag/PR 不自动运行。
- 桌面三平台步骤一致：checkout → pnpm / Node 24 → `pnpm install --frozen-lockfile` → `pnpm type` → `pnpm lint` → `pnpm build` → Go 构建 → `pnpm desktop:build` → electron-builder → artifact/Release；Linux 额外打服务端 ZIP。
- Go 二进制由 `scripts/build-desktop-backend.mjs` 构建（`CGO_ENABLED=0`、`-trimpath`、`-ldflags "-s -w -X …buildinfo.Version=…"`），输出 `desktop/build/backend/bin/chat-deepseek[.exe]`；tag 运行时 `VERSION` 是 tag 名，分支运行是提交 SHA。
- `electron-builder.yml`：`appId=com.chatdeepseek.desktop`、安装/显示名 `productName=Deepchat`（窗口内品牌与 zip 产物名仍是 chat-deepseek）、Linux 图标 `desktop/assets/icons/whale.png`、Windows/macOS 图标 `desktop/assets/icons/gnome/chat-deepseek.svg`（electron-builder 按平台转成 ico/icns）、`extraResources` 把 `desktop/build/backend/bin` 放到 `resources/bin`；输出在 `release/desktop/`，不复用根 `dist/`。
- 平台 target：Linux/macOS 出 `zip`（x64 / arm64），Windows 出 NSIS 单文件安装包再压成只含 setup 的 zip；统一 `--publish never`；macOS 未签名、Windows setup 未签名。
- 服务端 ZIP 只发 Linux：`chat-deepseek-v<version>-linux-server-amd64.zip`，根目录只有二进制与 `README.md`、`LICENSE`、`THIRD_PARTY_NOTICES.md`。
- 产物名：`chat-deepseek-v<version>-{linux-amd64,macos-arm64,windows-amd64}.zip`；`<version>` 取 `package.json`，与发布 tag 一致。三个 workflow 可并行，tag 上运行时把各包上传到同一个 Release（创建/上传做 6 次重试）；分支运行只保留 artifacts（30 天）。
- Android 独立 workflow：job 带 `environment: Releases`，签名密钥放该 environment 的 **secrets**（不是 Actions variables）。步骤：checkout → JDK 21 / Node 24 / Go 1.27 → Android SDK 35 + NDK 27.2.12479018 → Gradle 8.10.2（仓库不提交 gradlew）→ 校验 tag 与 `package.json` → `go test ./...` → `scripts/build-android-native.sh` → 解 keystore → `gradle testDebugUnitTest assembleRelease` → `apksigner`/`aapt2`/`.so` 校验 → artifact/Release。不跑 pnpm。
- Android 的 Go 二进制不嵌 Web UI（`internal/webui/webui.go` 是 `//go:build !android`，`webui_android.go` 返回 404），`libchatd.so` 约 13MB（带 Web UI 约 17.6MB）；workflow 断言 `.so` 不含 `dist/index.html`、体积小于 15MB、LOAD 段 16KB 对齐。
- Android release 开 R8 + resource shrink；`android/app/proguard-rules.pro` 只补 WebView JS 桥与 JLaTeXMath 的反射点；`mapping.txt` 作为 CI artifact（不进 Release 资产），崩溃时 `retrace`。APK 资产名 `chat-deepseek-v<version>-android-arm64.apk`。
- Android 签名 secrets（`Releases` 环境）：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`；可选 `ANDROID_KEYSTORE_TYPE`（默认 PKCS12）。keystore 用 keytool 生成 PKCS12、`base64 -w0` 后贴入 `ANDROID_KEYSTORE_BASE64`。
- CI 跑不了 arm64 APK：签名、R8、资源裁剪、`.so` 都是静态校验；发布前要在真机做一轮冒烟（清单见 `docs/android-product.md` §7）。

## 5. 版本与 tag

- `package.json` 版本 `0.1.7-official0.1.4`；major 跟随上游，带 `official` 后缀。它是合法的 semver 预发布版本，排序在 `0.1.4` 之前，不替代正式版。
- 自己的发布 tag 带 `v`：`v<版本>-official<上游版本>`，与上游 `vX.Y.Z` 不混用；Android 的 tag 与 `package.json` 不一致时 workflow 直接失败。Android `versionCode = (major*10000 + minor*100 + patch)*100 + officialPatch`（`0.1.7-official0.1.4` → `10704`；上游 patch 必须小于 100）。

## 6. 环境限制

- **pnpm store / Go 缓存**：全局 store 与默认 `GOPATH`/模块缓存在 workspace 外，沙箱下 `pnpm type/lint/build` 前的自动安装检查可能报 store 锁或只读（脚本仍会执行并通过，依赖未变可忽略，要装可 `--store-dir $PWD/.cache/pnpm-store`）；Go 构建/测试把缓存指到 `.cache/`：`export GOPATH=$PWD/.cache/gopath GOMODCACHE=$PWD/.cache/gopath/pkg/mod GOCACHE=$PWD/.cache/go-build`。临时文件只放 `.cache/` 或 `.tmp/`（`.tmp/` 用完即删，`.cache/` 可留；均 gitignore）。
- **Android Gradle home 必须可写**：只读 home 会报 `Could not initialize native services` / `validateSigningDebug`。用工作区里已 gitignore 的 `.cache/gradle` 跑（见 §1 命令）；`~/.android` 只读时还会有一行 analytics 警告，不影响构建。
- **上游连通性**：`git ls-remote` 可能超时；同步失败先查网络或代理。代理地址不要写进仓库。

## 7. 历史决策（仍是硬约束的条目）

- **Docker**：不作为一等发布形态；NAS/远程方向是 SSH + 二进制 + 主机 supervisor（systemd、tmux、计划任务）。
- **systemd**：只支持 Linux systemd；默认 user unit，`--system` 需 root/`--run-as`/显式 `--data-dir`；install 只写 unit + `daemon-reload` 不启动；开机自启与立即启动分开；linger 只提示不执行 sudo；不提供 daemon/PID、日志命令、静态 unit。
- **`backup_dir`**：放 `config.json`；优先级 `--backup-dir` > config > `data/backups`；`config set` 用原始 JSON map 更新并保留未知字段；`config.json` 会进备份 ZIP。
- **CLI 登录态**：按 shell 隔离、固定 15 分钟；Linux `$XDG_RUNTIME_DIR/chat-deepseek/sessions/`，macOS `$TMPDIR/...`，Windows `%LOCALAPPDATA%\chat-deepseek\run\sessions\`；目录 0700、文件 0600，数据库只存哈希；父进程链 Linux 读 `/proc`、macOS `sysctl`、Windows Toolhelp（Windows 真机未验证）。
- **存储迁移**：v1 已移除 localStorage/IndexedDB，旧数据不自动迁移；需保留历史先用旧版导出 ZIP 再导入。
- **UI 文案**：标题与 `appName` 为 `Deepseek`；字标用 DM Sans 700（OFL），鲸鱼标志来自 Simple Icons（CC0-1.0），来源与商标说明见 `THIRD_PARTY_NOTICES.md`。
