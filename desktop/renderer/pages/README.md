# desktop/renderer/pages — 四个管理页面

页面只往纸面里画内容：外壳（侧栏玻璃 + 纸面板）由 `../app/frame` 提供，页面不要重复实现。

## 约定

- 一个页面一个目录：`<id>/index.tsx` 命名导出 `XxxPage`，样式放 `<id>/*.module.css`；状态机与读写逻辑放同目录的 `use*.ts`，页面文件只保留布局与组合。
- 页面结构固定为 `<PageHead title="服务" actions={…} />` + `<PageBody>…</PageBody>`，两者从 `../../app` 引入；`PageBody` 已处理左右 32 留白、底部 28、纵向 16 间距与剩余高度。
- 颜色/字号/间距/圆角只能用 `../../ui` 的组件和 `--*` 变量；**不写裸色值、不新造 token、不引第三方库、不加图标库**（需要新图标就和设计系统一起加）。
- 内容层永远不透明；玻璃只出现在侧栏、对话框、Toast。文案用中文（桌面端 v1 不做多语言）。

## 数据

页面只通过 `../app` 的 `useRequest` / `useHost` / `useHostEvent` / `useServiceStatus` 取数，方法→参数/结果类型在 `../../../contract`，
方法契约见 `docs/ipc.md`。**渲染层只在 Electron 里运行**：`window.host` 由 preload 注入，没有浏览器替身、也不写 fixtures。

| 页面 | 方法                                                                                                           |
| ---- | -------------------------------------------------------------------------------------------------------------- |
| 服务 | `useServiceStatus`、`service.start/stop/restart`、`service.logs`、`desktop.openUrl` + 事件 `event.service.log` |
| 账户 | `auth.whoami`、`auth.login`、`auth.logout`、`account.list/add/password/delete`                                 |
| 备份 | `useServiceStatus`、`backup.list/create/restore/delete`                                                        |
| 设置 | `config.get`、`config.set`、`useServiceStatus`、`service.install/uninstall`、`desktop.dataDir(.set)`           |

- 服务状态只有 `useServiceStatus()` 一份，后台每 5 秒静默刷新；页面不要再 `useRequest('system.status')`，也不要在读失败时拿旧 data 冒充当前状态。
- 服务页的「打开页面」由 `system.status.service.listen`（`host:port`）推导，`0.0.0.0`/`::`/`[::]`/空 host 回落 `127.0.0.1`；`desktop.openUrl` 只接受 http/https。自动打开只在用户点「启动服务」且进入 `running` 后触发一次，页面加载时服务本来就在跑不自动弹浏览器。
- 设置页安装对话框的 `service.install({force, enable})` 结果带 `warnings`，必须在对话框里展示（例如 linger 未开启），不能只弹 Toast 就关；`system.status.service.linger` 决定 linger 文案与命令。
- 服务页主操作只看 `system.status.service.state`：`running` → 重启/停止，`stopped` → 启动，`unknown` → 禁用。没装 systemd 也能启停（ipc 托管本地 `serve` 子进程），所以 `installed`/`supported` 不参与按钮判断。
- `mode` 与 `state` 正交，只用来展示「管理方式」：用 `serviceModeLabel(mode, state)`，不要自己再写一套映射。
- 读失败显示错误说明 + 重试，不能把空数据显示成空态；真正的空列表才用 `ui/EmptyState`。写失败统一走 `normalizeHostError`，用 Toast 显示 `message`（`code` 只做分支判断）。
- 写成功后 `reload()` 相关读请求；写方法串行且并发顺序不保证，一次只允许一个在途操作。
- 页面不读 `window.location.hash`；hash 只由外壳路由使用。

## 视觉验收

规范见 `docs/desktop-visual.md`。组件总览 `gallery.html` 仍可在浏览器里截图；**四个管理页面必须在 Electron 里用真实 ipc 核对**，
因为没有浏览器替身：

```sh
pnpm desktop:build
pnpm desktop:start   # 真实窗口；至少切一遍四个页面与亮/暗主题
```

## 不要动

`ui/`（设计系统）、`app/`（外壳与契约）、`contract/`（方法映射）、`pages/index.ts`（注册表）、别的页面目录、
`desktop/main.ts` 与 `desktop/main/`、根 `package.json` 与依赖。

## 门禁

在仓库根跑，全绿才算完：

```sh
./node_modules/.bin/tsc -p desktop/tsconfig.json --noEmit
./node_modules/.bin/oxlint desktop/renderer
./node_modules/.bin/oxfmt --check desktop/renderer
```
