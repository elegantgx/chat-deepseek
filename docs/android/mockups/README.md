# Android 界面示意（静态稿）

> 这是**静态界面示意**，不是产品代码；用途见 `docs/android-product.md` §8。
> `screens/` 与 `mockup.css` 是唯一源；`shots/` 是渲染出来的派生品，**不进版本库**。

## 目录

```text
screens/            47 张屏 + 37 的 13 张中间态稿，每个一个自包含 HTML（共用 mockup.css）
mockup.css          全部样式；暗色规则在 @media (prefers-color-scheme: dark)
assets/             稿子里引用的位图（站内浏览与图片大图用的真实网页截图）
shots/              渲染结果：shots/*.png 浅色、shots/dark/*.png 深色（gitignore）
```

- 编号 44–47 是后补页面（测试成功 / 连接失败 / 本机登录 / 退出登录确认），按追加顺序编号，前 43 张不重排。
- **37 的 13 张中间态稿不是新路由，也不编号**：`chat-main-thinking`、`chat-main-thinking-open`、
  `chat-main-streaming`、`chat-main-files`、`chat-main-stopped`、`chat-main-reply-failed`、
  `chat-main-attach`、`chat-main-image-viewer`、`chat-main-reveal`、`chat-main-autoread`、
  `chat-main-images-single`/`double`/`triple`。改它们不用动 §8.1 的出口表。
- **这 13 张是视觉阶段的参考，也是附件相关决策的事实源**：附件的位置与卡形已按稿实现
  （已发送附件全部在气泡上方一行、输入卡内待发附件 + ×、图片大图查看）；其余视觉（配色/字体/间距、
  手抄图标、气泡形状、输入卡外形、思考限行窗口与渐隐、等待三点动画、顶栏 66dp）按「一次换装」推进。
  判据见 `docs/android-render.md` §5.2。
- **稿子定的是结构、层次、信息密度、语气，不是像素契约**：Compose 不逐像素还原 HTML，
  判据是「是不是同一套设计语言」。

## 聊天这一组已定的结论

- **输入卡右侧只有两个按钮**：一个「+」（打开下方拍照/相册/文件三入口，展开时变「×」）与发送/停止；
  没有独立麦克风/回形针按钮。语音输入是**输入为空时长按输入框**，placeholder 固定「发消息或按住说话」。
- **待发附件在输入框内部、文字上方**：图片 72×64、文件卡约 178×64，左侧浅灰圆角图标块（44）+
  右侧「文件名 / 大小」两行，右上角卡内灰色实心圆 ×，两卡等高；上传中半透明底 + 转圈，
  失败红边 + 红色上传态小字（第二行「上传失败 · 重试」）。见 `chat-main-files`、`chat-main-attach`。
- **已发送附件全部排在气泡上方一行**，是待发卡的同一套卡形等比缩小（图片 60×54、文件卡 150×54），
  所有卡等高、整行贴右；已发送所以没有 ×、不可点击。排布见 `chat-main-images-*`。
- **图片大图查看**：黑底全屏、等比完整显示、右上「关闭」文字按钮；双指缩放 1–5x、拖动、双击回 1x
  是交互，稿子不画手势。
- **发送后揭示**：`chat-main-reveal` 是中间视角——用户气泡已滚出视口、只露一点下沿，右下角浮一个
  下箭头；「一屏约 2.5 秒匀速滚到气泡完全移出、触摸即停、箭头只跳一次」是交互，不画动画。
- **顶栏自动朗诵**：默认静音（`i-mute`，Lucide volume-x），开启时换音量图标（volume-2）；
  开关是全局的，切静音立即停声，手动点某条「朗读」是一次性的。静音按钮在 37 与 11/12 同一位置。
- **39 是底部升起的抽屉里选纯文本**：形态同 42（顶角 24、`--card` 表面、居中标题、右上 ✕），更高（占屏 64%）；
  抽屉里是纯文本（不套 Markdown），可在抽屉内选中复制；主界面正文没有内联选中与「复制整条」。
- **12 保持覆盖式左侧抽屉**；聊天页右滑进 12、抽屉内横滑回 37 是交互。

## 中间态不必单独出稿

设计语言清楚后，同一页面在另一种数据下的样子由现成 class 组合即可，缺稿不等于缺设计；
只有需要**改结构或改判据**时才值得补一张稿。

## 直接看与渲染截图

浏览器直接打开任意 `screens/*.html`（无需构建、无外部依赖）；深色切换系统/浏览器深色偏好即可，
不要另建文件。画布 390×844 CSS px、设备像素比 2，输出固定 780×1688；深色靠 `--force-dark-mode` 命中
`prefers-color-scheme: dark`。

```sh
cd docs/android/mockups/screens
google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --user-data-dir=/tmp/chrome-shot \
  --force-device-scale-factor=2 --window-size=390,844 \
  --screenshot=../shots/chat-main.png "file://$PWD/chat-main.html"
```

深色版加 `--force-dark-mode`、输出到 `../shots/dark/`；全量重渲染用同一命令对 `*.html` 循环。
`--user-data-dir` 必须指向临时目录：用默认配置目录会把浏览器登录态一起写进去。

## 改稿纪律

- 只改 `screens/` 与 `mockup.css`；`shots/` 随时可重生成，不要手工修图。
- 图标除手抄路径外，circle-plus、volume-x / volume-2、「回到底部」的 arrow-down 来自
  [Lucide](https://lucide.dev/icons/)（ISC，见 `THIRD_PARTY_NOTICES.md`），在稿子里内联为
  `i-add-circle` / `i-mute` / `i-volume-2` / `i-chevron-down`，统一 24×24 描边、线宽 1.6、圆头。
- 稿子里不写真实用户数据、接口地址、token；示例值用 `127.0.0.1`、占位文本。
- `assets/browse-page.png` 是真实网页截图（不是画的）：用 `--virtual-time-budget=12000` 截
  `screens/chat-browse.html` 里 `<img>` 的 `alt` 地址，站点地址不在稿子里硬编码。
- 每张稿对应 `docs/android-product.md` §8 的一条结论，改动前先看那条是否已拍板；稿子与产品文档冲突时先问。
