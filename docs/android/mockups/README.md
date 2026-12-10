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

- 编号 44–47 是后补页面，按追加顺序编号，前 43 张不重排。**37 的 13 张中间态稿不是新路由、也不编号**：`chat-main-thinking`、`chat-main-thinking-open`、`chat-main-streaming`、`chat-main-files`、`chat-main-stopped`、`chat-main-reply-failed`、`chat-main-attach`、`chat-main-image-viewer`、`chat-main-reveal`、`chat-main-autoread`、`chat-main-images-single`/`double`/`triple`；改它们不用动 `docs/android-product.md` §8.1 的出口表。
- 稿子定的是结构、层次、信息密度、语气，不是像素契约，判据见 `docs/android-visual.md`。

## 截图

浏览器直接打开任意 `screens/*.html`（无需构建、无外部依赖）；深色切换系统/浏览器深色偏好即可，不要另建文件。画布 390×844 CSS px、设备像素比 2，输出固定 780×1688；深色靠 `--force-dark-mode` 命中 `prefers-color-scheme: dark`。

```sh
cd docs/android/mockups/screens
google-chrome --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --user-data-dir="$PWD/../../../../.cache/chrome-shot" \
  --force-device-scale-factor=2 --window-size=390,844 \
  --screenshot=../shots/chat-main.png "file://$PWD/chat-main.html"
```

深色版加 `--force-dark-mode`、输出到 `../shots/dark/`；全量重渲染用同一命令对 `*.html` 循环。`--user-data-dir` 必须指向临时目录（默认配置目录会写入浏览器登录态），仓库内放 `.cache/`。

## 已知的稿子与实现差异

- 38 稿子把长按浮卡画在右下，只是样式参考；真机在手指位置弹出并自动避让屏幕边缘，38 的出口与动作不变。

## 改稿纪律

- 只改 `screens/` 与 `mockup.css`；`shots/` 随时可重生成，不要手工修图。
- 图标除手抄路径外，circle-plus、volume-x / volume-2、「回到底部」的 arrow-down 来自 [Lucide](https://lucide.dev/icons/)（ISC，见 `THIRD_PARTY_NOTICES.md`），在稿子里内联为 `i-add-circle` / `i-mute` / `i-volume-2` / `i-chevron-down`，统一 24×24 描边、线宽 1.6、圆头。
- 稿子里不写真实用户数据、接口地址、token；示例值用 `127.0.0.1`、占位文本。`assets/browse-page.png` 是真实网页截图（不是画的）：用 `--virtual-time-budget=12000` 截 `screens/chat-browse.html` 里 `<img>` 的 `alt` 地址，站点地址不在稿子里硬编码。
