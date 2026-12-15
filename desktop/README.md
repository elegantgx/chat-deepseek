# desktop/ — Electron 桌面端

状态：**可用**。窗口、preload 桥、Go `ipc` 子进程、渲染层热更都通了；视觉按 `docs/desktop-visual.md`
定稿，服务/账户/备份/设置四个页面已接真实 `ipc`。已接 electron-builder（Linux/macOS 便携 zip、
Windows NSIS 安装包）；代码签名、公证与自动更新没做。

技术选择：主进程/preload 用 `tsc` 直接编译（不引 bundler），渲染层用 rspack（`target: web`）打包，
`index.html` 由 Electron `loadFile` 走 `file://` 加载。依赖全部复用仓库根 `node_modules`，
`desktop/` 下**不装 node_modules、不生成 lockfile**。

## 目录

```text
desktop/
  main.ts            入口：app 名、单实例、whenReady → main/app.run
  main/              主进程模块，组合根在 app.ts
    paths.ts         XDG 路径、sessionData/crashDumps、旧缓存清理
    data-dir.ts      数据目录解析/校验（只做决策，迁移实现不在这里）
    migrations.ts    兼容性迁移：旧数据目录迁移、旧 Chromium 缓存清理
    desktop-settings.ts  desktop.json 原子读写
    gpu.ts           软件合成判定 + GPU 崩溃标记
    backend.ts       spawn Go、NDJSON 分帧、JSON-RPC 配对与超时
    local-methods.ts desktop.* 本地方法
    ipc.ts           ipcMain 路由与主进程→渲染层事件
    window.ts        BrowserWindow、显示兜底、DevTools
  preload.ts         预加载：只向 window.host 暴露 request / onEvent
  ipc.d.ts           低层 preload 契约（HostApi / HostReply / window.host 声明）
  contract/          方法→参数/结果映射 + 数据结构（三端共享，纯类型）
  rspack.config.ts   渲染层构建配置（输出 dist/renderer）
  tsconfig.json      渲染层类型检查（noEmit）；tsconfig.main.json 主进程 + preload → dist
  package.json       仅声明 "type": "commonjs" + main 入口，无依赖
  renderer/
    index.html       挂载点；main.tsx 挂载 React
    app/             外壳：frame、hash 路由、主题、host 上下文、服务状态、状态栏
    pages/           服务 / 账户 / 备份 / 设置四个页面（状态在 use*.ts，页面只画纸面内容）
    ui/              设计系统：token、按钮、卡片、表格、对话框、Toast 等
    gallery/         组件总览页（单独入口，浏览器里可截图）
  assets/icons/      图标 whale.{png,ico,icns,svg} 与 gnome/chat-deepseek.svg（提交）；build/ 是生成的 Go 后端（不提交）
```

`desktop/package.json` 的 `"type": "commonjs"` 是必需的：根 `package.json` 是 `"type": "module"`，
Node/Electron 按**最近的 package.json** 决定 `.js` 的模块格式。`dist/preload.js` 在 `sandbox: true`
下必须是 CommonJS（Electron 不支持沙箱 preload 走 ESM）；`dist/main.js` 是 CJS，`__dirname` /
`require('electron')` 现成。这个文件不声明依赖，所以不会产生 `desktop/node_modules` 或第二个 lockfile。

## 构建与运行

在仓库根执行：

```sh
./node_modules/.bin/tsc -p desktop/tsconfig.json --noEmit          # 渲染层类型检查
./node_modules/.bin/tsc -p desktop/tsconfig.main.json               # 主进程 + preload → dist/
./node_modules/.bin/rspack build -c desktop/rspack.config.ts        # 渲染层 → dist/renderer/
./node_modules/.bin/electron desktop/dist/main.js                   # 启动（真实窗口）
```

根 `package.json` 已收录等价入口：`pnpm desktop:build`（主进程 tsc + 渲染层 rspack）、
`pnpm desktop:start`、`pnpm desktop:check`。脚本内部写死 `./node_modules/.bin/...`，不依赖 `PATH`
里的 `pnpm`/`npx`（本机 corepack 缓存落在只读家目录），也不加 `--no-sandbox`。

桌面端没有隐藏窗口的测试模式：验收直接启动真实窗口。需要不污染真实目录时，用隔离的
`XDG_CONFIG_HOME`/`XDG_CACHE_HOME`/`XDG_DATA_HOME` 启动（见 `docs/operations.md` §3.4）；
家目录只读时 Chromium 仍会 SIGTRAP，可临时 `--user-data-dir=$PWD/tmp/electron-userdata`（仅测试参数）。

## 开发热更

```sh
# 终端 1：渲染层 dev server（8092，HMR）
./node_modules/.bin/rspack serve -c desktop/rspack.config.ts
# 终端 2：让主进程加载 dev server 而不是 file://（仅未打包时生效）
CHAT_DEEPSEEK_RENDERER_URL=http://localhost:8092 ./node_modules/.bin/electron desktop/dist/main.js
```

只改 `renderer/**` → HMR 生效；改 `main.ts`/`main/**`/`preload.ts` 要重跑 `tsc -p desktop/tsconfig.main.json`
并重启 Electron。生产/默认路径始终是 `file://dist/renderer/index.html`，不依赖 dev server。

## window.host 契约

preload 用 `contextBridge` 暴露，且只暴露这两个方法；渲染层拿不到 `ipcRenderer` 和 Node：

```ts
window.host = {
  request(method: string, params?: unknown): Promise<unknown>
  onEvent(cb: (method: string, params: unknown) => void): () => void
}
```

- `request` 成功时 resolve Go 的 `result` 原值；失败时 **reject 一个纯对象 `{code: string, message: string}`**
  （`HostErrorPayload`）。不要指望它是 `Error` 实例：`Error` 跨 `contextBridge` 会被重建、自定义字段会丢。
  判断分支只看 `code`，`message` 仅用于展示。
- `onEvent` 返回取消订阅函数，重复调用安全；`useEffect` 清理时必须调用。
- `desktop.*`（数据目录读写、打开页面）是**主进程本地方法**，不转发 Go。
- 渲染层只在 Electron 里运行；`HostProvider` 拿不到 `window.host` 会直接报错，不要加浏览器替身或 fixtures。
- 低层契约在 `desktop/ipc.d.ts`；方法名、参数与结果类型在 `desktop/contract/methods.ts`，页面 `host.request` 已按它推导，不要写 `as` 断言。

## 主进程能产生的事件

| method | params | 时机 |
| --- | --- | --- |
| `event.backend.state` | `{available, binary?, reason?}` | 子进程 spawn 成功 / 启动失败 / 意外退出 |
| 其它 `event.*` | 原样转发 | Go stdout 上无 `id` 的帧（如 `event.service.log`） |

## 与 Go 的通信

- 启动：`<CHAT_DEEPSEEK_BIN 或 $PWD/chat-deepseek> ipc --data-dir <数据目录>`，stdio 三根管道都接管；协议细节以 `docs/ipc.md` 为准。
- 主进程**只按 `id` 配对转发，不解析业务字段**：`id` 自增分配（数字），响应可能乱序；单条请求 10s 未响应 reject `code: 'timeout'`；子进程退出时 reject 所有挂起请求。
- 子进程 stderr 按行加 `[backend]` 前缀转发到主进程 `console.error`，不丢弃；子进程起不来（文件不存在、无 `ipc` 子命令、立即退出）不会崩窗口，请求一律 reject `backend_unavailable`。

错误码映射（渲染层拿到的 `error.code`）：

| code | 来源 |
| --- | --- |
| `backend_unavailable` | 二进制不存在 / 未启动 / stdin 写失败 / 已退出 |
| `backend_exited` | 请求挂起期间子进程退出 |
| `timeout` | 10s 超时 |
| `invalid_request` | `request()` 的 method 不是非空字符串 |
| `backend_error` | Go 的 error 缺 `code` 或形状不对 |
| 其它字符串 | Go 的 `error.code` 原样透传（`bad_request`/`not_found`/`permission_denied` 等） |

## 数据目录与本地设置

启动 Go 后端时 `--data-dir` 的解析优先级（先命中者生效）：`CHAT_DEEPSEEK_DATA_DIR` 环境变量（非空即覆盖）
> `<configDir>/desktop.json` 的 `dataDir` > 平台默认数据目录。

`<configDir>` 由 `app.getPath('appData')` + `chat-deepseek` 拼出（Linux `~/.config/chat-deepseek`，
macOS `~/Library/Application Support/chat-deepseek`，Windows `%APPDATA%\chat-deepseek`）。
它只放 `desktop.json`。路径仍用 `app.getPath('userData')` 获取（会跟随 `--user-data-dir`）；
这个调用会顺手把目录建出来；空目录只在进程退出时删除（运行期间不删，避免和设置写入竞争），
保存过 `desktop.json` 的目录则保留。
Chromium 的 `userData` / `sessionData` / `crashDumps` 在 ready 之前改到缓存目录，单实例锁与 GPU 标记
也落在那里；旧配置目录里的 Chromium 缓存/存储/词典/崩溃转储按白名单清一次，`desktop.json` 与数据目录
不在清理范围。

| 平台 | 配置（`desktop.json`） | 运行期 / 缓存 | 数据 |
| --- | --- | --- | --- |
| Linux | `~/.config/chat-deepseek` | `~/.cache/chat-deepseek` | `~/.local/share/chat-deepseek/data` |
| macOS | `~/Library/Application Support/chat-deepseek` | `~/Library/Caches/chat-deepseek` | `<configDir>/data` |
| Windows | `%APPDATA%\chat-deepseek` | `%LOCALAPPDATA%\chat-deepseek\cache` | `%LOCALAPPDATA%\chat-deepseek\data` |

Linux 老版本把数据放在 `<configDir>/data`（`~/.config/chat-deepseek/data`）；Windows 老版本在
`<configDir>/data`（`%APPDATA%\chat-deepseek\data`）。首次启动时如果目标不存在、旧目录存在，且
**没有已安装的 systemd unit、没有 `chat.db-wal`/`-shm`、不是符号链接、与目标同文件系统**，就 `rename`
到新位置；任一条件不满足就继续用旧目录，stderr 出现「保留旧数据目录」。迁移是原子的，失败不动源目录。
macOS 的旧目录就是新默认值（`<configDir>/data`），不触发迁移。
`desktop.json` 显式保存过 `dataDir` 或设置了 `CHAT_DEEPSEEK_DATA_DIR` 时完全按显式值，不迁移。

`desktop.json` 只存桌面端自己的设置（当前只有 `dataDir`），读取容错（不存在/坏 JSON/非字符串都按未设置处理，
只写 stderr），写入用「同目录临时文件 + rename」。

### 本地方法 `desktop.dataDir` / `desktop.dataDir.set`

这两个方法由主进程本地处理，后端没启动也照常返回；与其它方法共用 `window.host.request` 通道。

```ts
await window.host.request('desktop.dataDir')
// { current: '…/data', saved: '', envOverride: null, restartRequired: false }
await window.host.request('desktop.dataDir.set', { dataDir: '/srv/chat-deepseek/data' })
```

- `current` 是**本次启动**真正传给 Go 的目录；保存只写 `desktop.json`，**重启应用后生效**；`restartRequired = saved !== '' && resolve(saved) !== current`。
- 校验失败 `bad_request`；`CHAT_DEEPSEEK_DATA_DIR` 已设置时返回 `unavailable`（界面不允许改）；写入失败或父目录不可写 `internal`。保存时用 `path.resolve` 规范化，不创建目标目录但预检父目录。

### 本地方法 `desktop.openUrl`

`desktop.openUrl({url})` 同样由主进程本地处理，用 `shell.openExternal` 交给系统浏览器；
**只接受 `http:`/`https:`**，参数不是对象、`url` 为空、解析失败或协议不对都返回 `bad_request`，
系统打开失败 `internal`，成功 `{ok: true}`。

## 设置页 config 字段表

`desktop/renderer/pages/settings/config-fields.ts` 按后端契约版本记录 config 字段（当前 v1）：
每个字段的 key、label、placeholder、hint 与前端校验都在表里，设置页的 `ConnectionCard` 直接按表渲染，
草稿、差异比较、字段错误也由同一张表驱动。

- 新增一个 config 字段：Go 侧 `configResult`/`config.set` 加字段，`contract/types.d.ts` 的
  `ConfigFieldKey` 加 key，再在表里加一行；不要往页面里复制 `<Field>` 或写“可能没有这个字段”的分支。
- 桌面端与后端同包发行，正常情况下只命中当前版本；不做按字段判空的兼容。
- 将来真的出现多版本并存，在表里按 `ipcVersion` 加一行并按 `system.capabilities.ipcVersion` 选表，
  而不是给单个字段加可选分支。

## 兼容性迁移

旧版本留下的路径/数据兼容代码统一放 `desktop/main/migrations.ts`，不要内联进 `paths.ts`、`data-dir.ts`、`backend.ts` 等正常模块。

- 一个迁移一个函数，输入输出显式；主流程只决定「要不要调用」，不复制迁移条件。
- 迁移必须幂等，失败不动源数据；能 `rename` 就不 `copy`。
- 迁移条件全部在函数内部校验，调用方只根据返回值决定回退。
- 新增一次性兼容逻辑时，先加函数和注释（为什么、何时可以删），再由组合根调用。

## 安全与窗口（固定配置，改之前先对齐）

- `contextIsolation: true`、`nodeIntegration: false`、`sandbox: true`。
- 窗口 1280×800、最小 1024×680，不设 `frame` / `titleBarStyle`；`title` 显式 `chat-deepseek`。
- `backgroundColor` 取 `nativeTheme.shouldUseDarkColors`（深色 `#1f1f1f` / 浅色 `#ffffff`），并在主题更新时同步，避免加载期白闪。
- `show: false`；`ready-to-show` 再 `show()`，加载完成 2.5s 仍未显示则强制显示。单实例：`requestSingleInstanceLock()` 失败直接退出，第二个实例只唤起已有窗口。
- 退出时先给子进程 stdin EOF（协议里的正常关闭），再 `SIGTERM` 兜底。

## Ozone 平台与窗口装饰（Linux）

主进程**不切 Ozone 平台**，跟随 Electron 自己的选择（Wayland 会话走原生 Wayland，X11 会话走 X11），
GPU 与浏览器始终是同一套平台。原因：平台在 `main.js` 执行前就已选好，
`app.commandLine.appendSwitch('ozone-platform', …)` 改不了浏览器进程，只会把开关塞进 GPU 等子进程，
形成「浏览器 Wayland + GPU 走 X11/GLX」的混合配置；Mesa iris 在这条路径上会 SIGSEGV
（`GPU process exited unexpectedly: exit_code=11`），而系统 Chrome 走纯 Wayland/EGL-GBM 没有这个问题。
这条混合路径别再引回来。

Wayland 会话里的窗口装饰由 Chromium 自绘（灰底方角），不是 compositor 画的 Adwaita；灰底和深色 UI
并置观感可接受，所以不为装饰切 X11。仍然不设 `frame: false` / `titleBarStyle`，不自绘窗口外壳。
需要确认实际后端时：`ELECTRON_ENABLE_LOGGING=1 … | grep -iE 'ozone|wayland|x11'`，或
`xwininfo -root -tree | grep -i chat-deepseek`（有 X 窗口才是 X11）。

## 打包

electron-builder 出三平台便携 zip，配置在仓库根 `electron-builder.yml`；产物写到 `release/desktop/`
（被根 `.gitignore` 的 `/release/` 覆盖），不使用根 `dist/`。先构建随包分发的 Go 后端，再编译主进程/渲染层，最后打包：

```sh
pnpm desktop:backend    # Go 后端 → desktop/build/backend/bin/chat-deepseek[.exe]
pnpm desktop:build      # 主进程 tsc + 渲染层 rspack
pnpm desktop:pack:linux # release/desktop/chat-deepseek-v<version>-linux-amd64.zip
pnpm desktop:pack:mac   # …-macos-arm64.zip（未签名，identity: null）
pnpm desktop:pack:win   # …-windows-amd64-setup.exe（NSIS；发布时再压成只含它的 zip）
```

- `productName=Deepchat` 只影响安装/显示名（macOS `.app`、Windows 安装目录与快捷方式）；窗口标题也是
  `Deepchat`，窗口内品牌仍是 `chat-deepseek`，zip 名由各平台 `artifactName` 固定。
- Linux zip 解压后就是应用目录（`chat-deepseek` + `resources/app.asar` + `resources/bin/chat-deepseek`）；
  macOS zip 根是 `Deepchat.app`（后端在 `Contents/Resources/bin/`）；Windows 安装后后端在 `<安装目录>\resources\bin\`。
- `extraResources` 把 `desktop/build/backend/bin/` 复制到 `resources/bin/`；主进程 `app.isPackaged` 时从
  `process.resourcesPath` 取，开发态先看 `CHAT_DEEPSEEK_BIN`，否则用仓库根 `chat-deepseek`。打包态缺文件返回可读的 `backend_unavailable`，不会静默崩。
- `desktop/package.json` 必须进 asar，且与 `desktop/dist/main.js` 保持最近关系，漏掉会让打包后的主进程按 ESM 解析、直接起不来。只打进 `desktop/dist/**` 与两份 `package.json`，`node_modules` 被排除。
- 打包会按需下载 Electron、NSIS 与 7zip 工具集：首次运行需要网络。macOS/Windows 仅由 CI 构建，未在本机实机验证；两者都不签名。

本机验收直接运行解压后的 `<dir>/chat-deepseek`：日志应出现
`[backend] 已启动 …/resources/bin/chat-deepseek ipc`；四个页面都能打开、服务能启停、退出后没有残留的
`chat-deepseek ipc` 子进程。用隔离 XDG 目录跑时，没保存过数据目录的话，退出后不应留下 `~/.config/chat-deepseek`；
保存过以后里面只有 `desktop.json`。

## 已知限制 / 未覆盖

1. **后端不自动重连**：Go 子进程退出后要重启应用；启动时二进制不可用（含打包漏带 `resources/bin`）时所有请求都是 `backend_unavailable`（窗口仍显示并带原因）。没有重试、退避、进程守护。
2. 渲染层没有 CSP、错误边界、i18n；路由只有 hash（`#service` 等），没有多窗口。
3. 主进程没有热重载，没有菜单定制、托盘、多窗口、deep link、自动更新。
4. 未在 Windows/macOS 实机验证；容器/CI 里 `$HOME` 只读时正常启动必须把 userData 指到可写目录，否则 Chromium SIGTRAP；`chrome-sandbox` 缺 setuid 时还要临时 `--no-sandbox`（仅测试用）。
5. **登录态绑定 ipc 进程**：桌面端会话文件按「PID + 进程启动时间」命名，TTL 12 小时并在每次成功请求后续期，进程退出会吊销；重启应用需要重新登录（v1 刻意不做「记住我」）。
6. **`service.*` 不依赖 systemd 也能用**：单元未装时由 ipc 托管 `chat-deepseek serve` 子进程，停止/重启/日志都走这条路径；本地进程跟着 ipc 走，桌面端退出会停止服务。Windows/macOS 上 ipc 被强杀时没有 `Pdeathsig`，子进程可能残留（仅兜底路径，正常关闭会显式回收）。
7. **首次使用在 GUI 里创建第一个用户**：`auth.whoami` 返回 `initialized:false` 时账户页显示创建表单、调 `auth.setup`；没有 Owner 时 `serve` 拒绝启动，服务页把「启动服务」换成「新建用户」并给出警告条。
8. **GPU 崩溃自动退回软件合成**：没有 `/dev/dri`、上次崩溃标记、显式 `--disable-gpu` 三种情况直接走软件合成；有 GPU 但驱动/沙箱不让用时 Chromium 会对 GPU 进程重试三次后 SIGTRAP，主进程收到第一次 `child-process-gone` 就写标记文件 `<cacheDir>/gpu-software` 并干净退出（不 `app.relaunch`，兜底子进程会抢单实例锁）。重新试硬件加速用 `CHAT_DEEPSEEK_GPU=on` 启动一次，或删掉标记文件。
9. **Wayland 窗口装饰**：由 Chromium 自绘（灰底方角），与深色 UI 并置可接受，不为此切平台；其它 compositor 与 Windows/macOS 未验证。可见窗口验收已在 Linux 跑通。
