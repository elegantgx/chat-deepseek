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
  main.ts            主进程：窗口、单实例、spawn Go 后端、NDJSON 转发、超时兜底
  preload.ts         预加载：只向 window.host 暴露 request / onEvent
  ipc.d.ts           三端共享的 IPC 类型契约（纯类型，不进产物）
  rspack.config.ts   渲染层构建配置（输出 dist/renderer）
  tsconfig.json      渲染层类型检查（noEmit）；tsconfig.main.json 主进程 + preload → dist
  package.json       仅声明 "type": "commonjs" + main 入口，无依赖
  renderer/
    index.html       挂载点；main.tsx 挂载 React
    app/             外壳：frame、hash 路由、主题、host 桥、mock 替身、状态栏
    pages/           服务 / 账户 / 备份 / 设置四个页面（只画纸面内容）
    ui/              设计系统：token、按钮、卡片、表格、对话框、Toast 等
    gallery/         组件总览页（单独入口，验收视觉用）
  assets/icons/      图标 whale.{png,ico,icns,svg}（提交）；build/ 是生成的 Go 后端（不提交）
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
./node_modules/.bin/electron desktop/dist/main.js                   # 启动
./node_modules/.bin/electron desktop/dist/main.js --smoke           # 冒烟：不显示窗口，自检后自退
```

根 `package.json` 已收录等价入口：`pnpm desktop:build`（主进程 tsc + 渲染层 rspack）、
`pnpm desktop:start`、`pnpm desktop:check`。脚本内部写死 `./node_modules/.bin/...`，不依赖 `PATH`
里的 `pnpm`/`npx`（本机 corepack 缓存落在只读家目录），也不加 `--no-sandbox`。

`--smoke`（或 `CHAT_DEEPSEEK_SMOKE=1`）**不会在屏幕上弹窗**：窗口始终 `show: false`。它等渲染层
`did-finish-load` 后打印 `[smoke] renderer loaded (window hidden)`，然后各打一次真实请求并验证本地方法：

- 主进程直连 Go 后端：`system.capabilities`；
- 渲染层 ↔ preload ↔ ipcMain：`window.host.request('system.status')`；
- 本地方法（不经过 Go）：在临时 userData 里写一次 `desktop.json`，再读回 `desktop.dataDir`。

800ms 后自动退出；4.5s 内渲染层没加载完会打日志并以退出码 1 结束。冒烟用 `mkdtemp` 建临时
userData，不碰真实配置目录、也不和用户正在跑的实例抢单实例锁，退出时删除。适合放 CI：无窗口、无残留、
退出码可判。**本机注意**：家目录只读时跑 `--smoke` 也要先把 `XDG_CONFIG_HOME` 指到可写目录
（如 `$PWD/tmp/xdg`），否则 Chromium 仍会在启动阶段 SIGTRAP；冒烟只隔离 userData，不管 `XDG_CONFIG_HOME`。
正常启动（不加 `--smoke`）若 userData 不可写，Chromium 会 SIGTRAP，可临时用
`--user-data-dir=$PWD/tmp/electron-userdata`（本地测试参数，不要写进产品启动脚本）。

## 开发热更

```sh
# 终端 1：渲染层 dev server（8092，HMR）
./node_modules/.bin/rspack serve -c desktop/rspack.config.ts
# 终端 2：让主进程加载 dev server 而不是 file://（仅未打包时生效）
CHAT_DEEPSEEK_RENDERER_URL=http://localhost:8092 ./node_modules/.bin/electron desktop/dist/main.js
```

只改 `renderer/**` → HMR 生效；改 `main.ts`/`preload.ts` 要重跑 `tsc -p desktop/tsconfig.main.json`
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
- 纯浏览器里直接开渲染层（没有 preload）时 `window.host` 是 `undefined`，页面要容忍。
- 类型定义在 `desktop/ipc.d.ts`，`tsconfig.json` 已 include。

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
> `<userData>/desktop.json` 的 `dataDir` > `<userData>/data`。`<userData>` 来自 `app.getPath('userData')`
（`app.setName('chat-deepseek')` 之后是 `~/.config/chat-deepseek`，macOS 为
`~/Library/Application Support/chat-deepseek`）。`desktop.json` 只存桌面端自己的设置（当前只有 `dataDir`），
读取容错（不存在/坏 JSON/非字符串都按未设置处理，只写 stderr），写入用「同目录临时文件 + rename」。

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

## 安全与窗口（固定配置，改之前先对齐）

- `contextIsolation: true`、`nodeIntegration: false`、`sandbox: true`。
- 窗口 1280×800、最小 1024×680，不设 `frame` / `titleBarStyle`；`title` 显式 `chat-deepseek`。
- `backgroundColor` 取 `nativeTheme.shouldUseDarkColors`（深色 `#1f1f1f` / 浅色 `#ffffff`），并在主题更新时同步，避免加载期白闪。
- `show: false`；正常模式 `ready-to-show` 再 `show()`，冒烟永不显示。单实例：`requestSingleInstanceLock()` 失败直接退出，第二个实例只唤起已有窗口。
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

- Linux zip 解压后就是应用目录（`chat-deepseek` + `resources/app.asar` + `resources/bin/chat-deepseek`）；
  macOS zip 根是 `chat-deepseek.app`（后端在 `Contents/Resources/bin/`）；Windows 安装后后端在 `<安装目录>\resources\bin\`。
- `extraResources` 把 `desktop/build/backend/bin/` 复制到 `resources/bin/`；主进程 `app.isPackaged` 时从
  `process.resourcesPath` 取，开发态先看 `CHAT_DEEPSEEK_BIN`，否则用仓库根 `chat-deepseek`。打包态缺文件返回可读的 `backend_unavailable`，不会静默崩。
- `desktop/package.json` 必须进 asar，且与 `desktop/dist/main.js` 保持最近关系，漏掉会让打包后的主进程按 ESM 解析、直接起不来。只打进 `desktop/dist/**` 与两份 `package.json`，`node_modules` 被排除。
- 打包会按需下载 Electron、NSIS 与 7zip 工具集：首次运行需要网络。macOS/Windows 仅由 CI 构建，未在本机实机验证；两者都不签名。

本机验收用 `--smoke`（窗口始终隐藏，不要裸跑可见窗口）：解压 `release/desktop/chat-deepseek-*-linux-amd64.zip` 后
`XDG_CONFIG_HOME=$PWD/tmp/xdg <dir>/chat-deepseek --smoke`，日志应含 `[smoke] backend binary -> … (exists=true)`、
`renderer loaded (window hidden)`、`system.status` 返回与 `desktop.openUrl file:// -> ERR:bad_request`，退出码 0。

## 已知限制 / 未覆盖

1. **后端不自动重连**：Go 子进程退出后要重启应用；启动时二进制不可用（含打包漏带 `resources/bin`）时所有请求都是 `backend_unavailable`（窗口仍显示并带原因）。没有重试、退避、进程守护。
2. 渲染层没有 CSP、错误边界、i18n；路由只有 hash（`#service` 等），没有多窗口。
3. 主进程没有热重载，没有菜单定制、托盘、多窗口、deep link、自动更新。
4. 未在 Windows/macOS 实机验证；容器/CI 里 `$HOME` 只读时正常启动必须把 userData 指到可写目录，否则 Chromium SIGTRAP；`chrome-sandbox` 缺 setuid 时还要临时 `--no-sandbox`（仅测试用）。
5. **登录态绑定 ipc 进程**：桌面端会话文件按「PID + 进程启动时间」命名，TTL 12 小时并在每次成功请求后续期，进程退出会吊销；重启应用需要重新登录（v1 刻意不做「记住我」）。
6. **`service.*` 不依赖 systemd 也能用**：单元未装时由 ipc 托管 `chat-deepseek serve` 子进程，停止/重启/日志都走这条路径；本地进程跟着 ipc 走，桌面端退出会停止服务。Windows/macOS 上 ipc 被强杀时没有 `Pdeathsig`，子进程可能残留（仅兜底路径，正常关闭会显式回收）。
7. **首次使用在 GUI 里创建第一个用户**：`auth.whoami` 返回 `initialized:false` 时账户页显示创建表单、调 `auth.setup`；没有 Owner 时 `serve` 拒绝启动，服务页把「启动服务」换成「新建用户」并给出警告条。
8. **GPU 崩溃自动退回软件合成**：没有 `/dev/dri`、上次崩溃标记、显式 `--disable-gpu` 三种情况直接走软件合成；有 GPU 但驱动/沙箱不让用时 Chromium 会对 GPU 进程重试三次后 SIGTRAP，主进程收到第一次 `child-process-gone` 就写标记文件 `<userData>/gpu-software` 并干净退出（不 `app.relaunch`，兜底子进程会抢单实例锁）。重新试硬件加速用 `CHAT_DEEPSEEK_GPU=on` 启动一次，或删掉标记文件。
9. **Wayland 窗口装饰**：由 Chromium 自绘（灰底方角），与深色 UI 并置可接受，不为此切平台；其它 compositor 与 Windows/macOS 未验证。`--smoke` 链路已在 Linux 上用真实二进制跑通（无窗口、临时 userData、退出码 0）。
