# desktop/renderer/ui — 桌面端设计系统

视觉规范见 `docs/desktop-visual.md`（已定稿），本目录是它的代码实现：

- `tokens.css` 是唯一的颜色/尺寸来源，值取自定稿规范；为组件层补了几个 token（`--nav-hover`、`--nav-sel-shadow`、`--sidebar-tint`、`--scrim`、`--on-accent`、`--knob`、`--btn-fill`、`--btn-fill-hover`、`--btn-fill-active`、`--gloss-strong`、`--seg-thumb-ring`）。
- 组件只吃 props，不做业务判断；颜色/字号/间距/圆角/阴影全部走 CSS 变量。
- 不引第三方库；图标是内联 SVG（24 网格、1.5 描边、round cap），随 `icons.tsx` 一起发。品牌标是例外：`renderer/assets/brand.svg` 由 rspack `asset/resource` 产出，侧栏、组件总览与 favicon 共用。
- 每个组件一个 `.tsx` + 同名 `.module.css`；统一从 `./index` 导入。

## 引入

```ts
import { Button, Card, CardHeader, Field, Table, type TableColumn } from '../ui'
```

`ui/index.ts` 会顺带引入 `tokens.css` 与 `global.css`（元素 reset + `.cd-sr-only`），页面不需要再单独引。

## 组件

| 组件 | 主要 props |
| --- | --- |
| `Button` | `tone?: primary\|secondary\|danger\|dangerSolid`、`size?: md\|sm`、`icon?` + 原生 button 属性 |
| `TextButton` | `tone?: accent\|quiet\|danger`、`icon?`；链接式操作（清屏/改密码/查看全部） |
| `Field` | `label`、`value`、`onChange?`、`type?: text\|password`、`readOnly?`、`disabled?`、`invalid?`、`error?`、`hint?`、`mono?`、`fullWidth?`、`autoFocus?`；不传 `onChange` 视作只读 |
| `Toggle` | `checked`、`onChange?`、`label`（无障碍名）、`disabled?`；渲染 `<button role="switch">` |
| `Segmented` | `options`、`value`、`onChange?`、`label`、`width?`；radiogroup 语义 + 左右方向键 |
| `StatusPill` | `status: running\|stopped\|error`、`label?` |
| `Badge` | `children` |
| `Card` / `CardHeader` / `CardFooter` | `grow?`、`clip?`；header 为 `title/meta/actions`，footer 为 `children/end` |
| `Table` | 泛型：`columns`（`key/header/width/align/render`）、`rows`、`rowKey`、`actions?`、`empty?`、`caption?` |
| `Sidebar` / `SidebarBrand` / `SidebarItem` | `brand`、`children`、`footer`；item 为 `icon/label/active/onClick/disabled` |
| `BrandMark` | 无 props；DeepSeek 鲸鱼品牌标（20×20），`SidebarBrand` 的 `icon` 传它 |
| `Paper` | `children`；顶/左 1px 轮廓、无圆角，高度由页面控制 |
| `Dialog` | `open`、`title`、`description?`、`children?`、`actions?`、`onClose?`、`size?: md\|sm`、`variant?: overlay\|contained` |
| `Toast` | `tone: success\|error`、`children`；自动消失由页面负责 |
| `WarningBanner` | `children`、`action?`；页面级警告条（服务/备份页共用） |
| `EmptyState` | `title`、`description?`、`icon?`、`action?`、`compact?` |
| `LogPane` | `lines`（`time/level/message/id?`）、`title?`、`count?`、`onClear?`、`footerAction?`、`emptyText?`、`height?` |

Button 统一走扁平填充：`primary` 用 accent 底，`secondary` / `danger` 共用 `--btn-fill`（`danger` 只改文字颜色），`dangerSolid` 用红底；没有高光、内描边或落影。

无障碍：按钮都是真 `<button>`，Field 用 `useId` 关联 label / 错误文案，输入聚焦有可见环，
Dialog 有 `role="dialog"` + `aria-modal`（overlay）+ Esc 关闭，Segmented 是 radiogroup。

## 组件总览

`desktop/renderer/gallery/` 是独立入口，构建后打开（`#dark` 深色、`#density` 纸面视图、
`#dark-density` 深色纸面视图；页面右上角也能切）：

```sh
./node_modules/.bin/rspack build -c desktop/rspack.config.ts
google-chrome --headless=new --no-sandbox --hide-scrollbars \
  --force-device-scale-factor=2 --window-size=1280,800 \
  --screenshot=tmp/gallery-light.png \
  file://$PWD/desktop/dist/renderer/gallery.html
```

默认视图按 12 列栅格排布，纸面视图演示 `Paper + Card + Table + LogPane`。

## 与定稿效果图的偏差

效果图是过程稿，不入库；以下是实现时按 CSS / 规范做的取舍：

- 按钮高 32：效果图画布标注写「高 30」，实际 `.btn` 是 32，按 CSS 实现。
- Field 的 label 用 12/18 次级文字色：效果图输入框上方那行 11px 灰字是画布标注，不是字段标签。
- Paper 只有 1px 轮廓、没有 `box-shadow`、没有圆角：定稿纸面板未定义投影，纸面左侧落影来自侧栏 `--glass-edge-shadow`；要加投影需新 token 与视觉确认。
- Dialog 的 `contained` 变体只用于总览样例（`left:40% + margin`），产品页面用 `overlay` 居中。
- 总览页没有「列表行」样例（那不是本套组件），该格换成了 Card 的 header/footer 样本。

## 已知缺口

- Toast 不带定时器，3 秒自动消失由页面调度。
- Dialog 已做焦点陷阱与关闭后焦点归还，但没有锁 `body` 滚动（桌面端页面自己滚，窗口本身不滚）。
