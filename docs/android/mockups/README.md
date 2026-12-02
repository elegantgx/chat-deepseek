# Android 界面示意（静态稿）

> 这是**静态界面示意**，不是产品代码。用途见 `docs/android-product.md` §8。
> `screens/` 与 `mockup.css` 是唯一源；`shots/` 是渲染出来的派生品，**不进版本库**。

## 目录

```text
screens/            47 张屏 + 37 的 13 张中间态稿，每个一个自包含 HTML（共用 mockup.css）
mockup.css          全部样式；暗色规则在 @media (prefers-color-scheme: dark)
assets/             稿子里引用的位图（站内浏览与图片大图用的真实网页截图）
shots/              渲染结果：shots/*.png 浅色、shots/dark/*.png 深色（gitignore）
```

> 编号 44–47 是后补的页面（测试成功 / 连接失败 / 本机登录 / 退出登录确认），按追加顺序编号，
> 前 43 张不重排，免得动到文档里所有「37–43」这类引用。
>
> `chat-main-thinking` / `chat-main-thinking-open` / `chat-main-streaming` / `chat-main-files` /
> `chat-main-stopped` / `chat-main-reply-failed` / `chat-main-attach` **不是新屏，也不编号**：
> 它们是 37 在同一条数据上的中间态（思考中、思考展开、流式中、附件、已停止、失败、
> 点「+」后输入卡下方的三入口瓷砖）。
> 2026-12-02 又补了 6 张 37 的中间态：`chat-main-image-viewer`（点图片后的全屏大图）、
> `chat-main-reveal`（发送后揭示停住、右下角「回到底部」下箭头）、
> `chat-main-autoread`（顶栏自动朗诵开启态），以及
> `chat-main-images-single` / `-double` / `-triple`（用户消息单图 / 双图 / 三图的排布）。
> **合计 13 张中间态稿，都不是新路由**，改它们不用动 §8.1 的出口表。
>
> **这 13 张是视觉阶段的参考，也是附件相关决策的事实源**：其中**附件的位置与卡形已按稿实现**
> （已发送附件全部在气泡上方一行、输入卡内待发附件 + ×、图片大图查看）；其余视觉（配色/字体/间距、
> 手抄图标、气泡形状、输入卡外形、思考限行窗口与渐隐、等待三点动画、顶栏 66dp）按既定口径
> **一次性换装**，不再逐屏混装。判据见 `docs/android-render.md` §5.2。
> `chat-main-attach` 的三入口在实现里是**输入卡下方内联的默认按钮**（不是底部抽屉），展开时「+」变「×」、
> 选完来源自动收起；三块瓷砖的视觉留到视觉阶段。

**稿子定的是什么**：结构、层次、信息密度、语气。它**不是像素契约**——Compose 不可能也不用
逐像素还原 HTML（字体度量、行高取整、阴影都不同）。判据是「是不是同一套设计语言」。

## 聊天这一组在 2026-12-02 统一后的几条定论

- **输入卡右侧只有两个按钮**：一个「+」（打开下方拍照/相册/文件三入口，展开时变「×」）与
  发送/停止；没有独立的麦克风/回形针按钮。语音输入是**输入为空时长按输入框**，
  placeholder 固定「发消息或按住说话」。流式中发送键换成同尺寸同位置的停止圆钮。
- **待发附件在输入框内部、文字上方**：卡形参考官方 App 的附件卡、整体小一档——图片是
  72×64 缩略图；文件卡约 178×64（长宽比按参考稿卡形收，不再拉长），左侧浅灰圆角图标块（44）
  + 右侧「文件名 / 大小」两行，右上角是卡内的灰色实心圆 ×；两张卡**等高**。
  上传中盖半透明底 + 静态转圈，失败红边 + 红色上传态小字（第二行换成「上传失败 · 重试」）。
  见 `chat-main-files`、`chat-main-attach`。
- **已发送消息的附件全部排在气泡上方的一行里**：卡片就是上面待发卡的**同一套卡形等比缩小**
  （图片 60×54、文件卡 150×54），一行排开、**所有卡等高**；文件卡同样「左侧图标块 + 右侧
  文件名/大小两行」，已发送所以没有 ×、不可点击。图片卡片排布见
  `chat-main-images-single|double|triple`。
- **图片大图查看**：黑底全屏、图片等比完整显示、右上角「关闭」（文字按钮）。
  **双指缩放 1–5x、放大后拖动、双击回到 1x** 是交互，稿子不画手势；见 `chat-main-image-viewer`。
- **发送后揭示 / 回到底部**：`chat-main-reveal` 是一个中间视角——用户气泡已滚出视口、只露一点下沿，
  右下角（输入卡上方）浮一个下箭头。「一屏约 2.5 秒匀速滚到气泡完全移出、触摸即停、箭头只跳一次」
  是交互，不画动画。
- **顶栏自动朗诵两种状态**：默认「静音」（`i-mute`，Lucide volume-x）；
  自动朗诵开启时换成音量图标（`i-volume-2`，Lucide volume-2，见 `chat-main-autoread`）。
  开关是全局的：切到静音立即停声；手动点某条的「朗读」是一次性的、不改开关。
  状态栏/顶栏的静音按钮在 37 与 11/12 都是同一个位置。
- **39 是在从底部升起的抽屉里选纯文本**：点 38 的「选择文本」后，37 压一层遮罩，底部升起一张
  抽屉（形态同 42 来源卡：顶部圆角 24、`--card` 表面色、居中标题「选择文本」、右上角 ✕ 关闭；
  比 42 再高一点，占屏 64%）。抽屉里是这条回复的**纯文本**——不套 Markdown 的粗体/代码/列表，
  超出就滚（滚动条隐藏，末行被屏幕下缘截住就是还有下文），可在抽屉内选中复制；正文里画了一段
  系统选区与 Compose 默认水滴手柄。**主界面正文不再有内联选中**，也没有「复制/全选」浮条和
  「复制整条」按钮：复制走选中后的系统浮条，关闭走 ✕（遮罩/系统返回同效）。
- **12 会话抽屉保持覆盖式左侧抽屉**（现有稿子形态，不动这一层）；聊天页右滑进 12、抽屉内横滑回 37
  是交互。

## 中间态不必单独出稿

设计语言清楚了，同一个页面在另一种数据下的样子直接由现成的 class 组合出来即可，缺稿不等于缺设计。
反过来，只有需要**改结构或改判据**时才值得补一张稿。

## 直接看

浏览器打开任意 `screens/*.html` 即可，无需构建、无外部依赖（字体与样式都在本地）。
深色版本不要另建文件，切换系统/浏览器的深色偏好即可。

## 渲染成截图

画布是 **390×844 CSS px、设备像素比 2**，所以输出固定 780×1688。深色靠
`--force-dark-mode`——它让 `prefers-color-scheme: dark` 命中，从而走 `mockup.css` 里的暗色规则。

```sh
cd docs/android/mockups/screens

# 浅色
google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --user-data-dir=/tmp/chrome-shot \
  --force-device-scale-factor=2 --window-size=390,844 \
  --screenshot=../shots/chat-main.png "file://$PWD/chat-main.html"

# 深色（同一张稿）
google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --user-data-dir=/tmp/chrome-shot \
  --force-dark-mode --force-device-scale-factor=2 --window-size=390,844 \
  --screenshot=../shots/dark/chat-main.png "file://$PWD/chat-main.html"
```

全量重渲染（47 张屏 + 13 张中间态 = 60 张 × 2）：

```sh
cd docs/android/mockups/screens
mkdir -p ../shots/dark
for page in *.html; do
  name=${page%.html}
  for mode in light dark; do
    out="../shots/$name.png"
    extra=""
    if [ "$mode" = dark ]; then out="../shots/dark/$name.png"; extra="--force-dark-mode"; fi
    google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
      --user-data-dir=/tmp/chrome-shot $extra \
      --force-device-scale-factor=2 --window-size=390,844 \
      --screenshot="$out" "file://$PWD/$page"
  done
done
```

`--user-data-dir` 必须指向临时目录：用默认配置目录会把浏览器带着你的登录态一起写进去
（这个坑踩过，`mockups/.cache/` 就是这么来的）。

## `assets/browse-page.png` 怎么来的

`screens/chat-browse.html` 与 `screens/chat-main-image-viewer.html` 里那张「真实网页/大图」
是**现场截的图**，不是画出来的：

```sh
google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --user-data-dir=/tmp/chrome-browse \
  --force-device-scale-factor=2 --window-size=390,760 --virtual-time-budget=12000 \
  --screenshot=../assets/browse-page.png "<站点地址>"
```

站点地址见 `screens/chat-browse.html` 里 `<img>` 的 `alt`。**`--virtual-time-budget` 不能省**：
那个站点的列表靠接口异步填充，不等待会截到「标题在、内容空的」半成品（这也是重截一次的原因）。
截图输出 780×1520，正好对应稿子里的 390×760。

## 改稿纪律

- 只改 `screens/` 与 `mockup.css`；`shots/` 随时可重生成，不要手工修图。
- 图标除手抄的路径外，输入卡「添加附件」的 circle-plus、顶栏的 volume-x / volume-2 与
  「回到底部」的 arrow-down 来自 [Lucide](https://lucide.dev/icons/)（ISC，见 `THIRD_PARTY_NOTICES.md`），
  在稿子里内联为 `i-add-circle` / `i-mute` / `i-volume-2` / `i-chevron-down` 符号；
  统一 24×24 描边、线宽 1.6、圆头。
- 稿子里不写真实用户数据、接口地址、token；示例值用 `127.0.0.1`、占位文本。
- 每张稿对应 `docs/android-product.md` §8 的一条结论，改动前先看那条是否已经拍板；
  稿子与产品文档冲突时先问，不要两边各写一套。
