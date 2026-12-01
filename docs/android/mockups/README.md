# Android 界面示意（静态稿）

> 这是**静态界面示意**，不是产品代码。用途见 `docs/android-product.md` §8。
> `screens/` 与 `mockup.css` 是唯一源；`shots/` 是渲染出来的派生品，**不进版本库**。

## 目录

```text
screens/            47 张屏 + 37 的 7 张中间态稿，每个一个自包含 HTML（共用 mockup.css）
mockup.css          全部样式；暗色规则在 @media (prefers-color-scheme: dark)
assets/             稿子里引用的位图（站内浏览用的真实网页截图）
shots/              渲染结果：shots/*.png 浅色、shots/dark/*.png 深色（gitignore）
```

> 编号 44–47 是后补的页面（测试成功 / 连接失败 / 本机登录 / 退出登录确认），按追加顺序编号，
> 前 43 张不重排，免得动到文档里所有「37–43」这类引用。
>
> `chat-main-thinking` / `chat-main-thinking-open` / `chat-main-streaming` / `chat-main-files` /
> `chat-main-stopped` / `chat-main-reply-failed` / `chat-main-attach` **不是新屏，也不编号**：
> 它们是 37 在同一条数据上的中间态（思考中、思考展开、流式中、附件、已停止、失败、
> 点附件后输入卡下方的三入口瓷砖）。
> **这 7 张是 3a-2 的设计参考，3a-1 不实现**（`chat-main-attach` 2026-12-02 补，
> 三入口的功能先以系统默认的底部抽屉落地，瓷砖视觉同样留到 3a-2）：3a-1 只用原生 Material3 保留思考展开/收起、
> 复制/朗读、重新生成/继续生成、分支切换、附件选择与上传态、发送/停止等交互，
> 不实现其中的布局/配色/图标/限行窗口。
> 判据见 `docs/android-render.md` §5.2（3a-2 的视觉规范），改它们不用动 §8.1 的出口表。

**稿子定的是什么**：结构、层次、信息密度、语气。它**不是像素契约**——Compose 不可能也不用
逐像素还原 HTML（字体度量、行高取整、阴影都不同）。判据是「是不是同一套设计语言」。

**中间态不必单独出稿**：设计语言清楚了，同一个页面在另一种数据下的样子（例如 02 在没有
「当前服务器」时本机卡不置灰、按钮可点）直接由现成的 class 组合出来即可，
缺稿不等于缺设计。反过来，只有需要**改结构或改判据**时才值得补一张稿。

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

全量重渲染（47 张 × 2）：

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

`screens/chat-browse.html` 里那张「真实网页」是**现场截的图**，不是画出来的：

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
- 图标除手抄的路径外，输入卡「添加附件」的 circle-plus 来自 [Lucide](https://lucide.dev/icons/)
  （ISC，见 `THIRD_PARTY_NOTICES.md`），在稿子里内联为 `i-add-circle` 符号。
- 稿子里不写真实用户数据、接口地址、token；示例值用 `127.0.0.1`、占位文本。
- 每张稿对应 `docs/android-product.md` §8 的一条结论，改动前先看那条是否已经拍板。
