# 第三方资源说明

## DeepSeek 鲸鱼标志

`src/components/base/WhaleLogo.tsx`、`src/assets/favicon.svg`、`desktop/assets/icons/whale.svg`、`desktop/assets/icons/gnome/chat-deepseek.svg`，以及由 `whale.svg` 渲染的 `desktop/assets/icons/whale.png`、`desktop/assets/icons/whale.ico`、`desktop/assets/icons/whale.icns` 中的鲸鱼路径来自
[Simple Icons 的 deepseek 图标](https://github.com/simple-icons/simple-icons/blob/develop/icons/deepseek.svg)。

- `desktop/assets/icons/` 下的图标文件由 `gui/assets/` 迁移而来，与已删除的 PySide6 外壳使用同一份 CC0 素材。
- Simple Icons 以 [CC0-1.0](https://github.com/simple-icons/simple-icons/blob/develop/LICENSE.md) 发布。
- DeepSeek 名称和鲸鱼标志是 DeepSeek 的商标/品牌资产；本项目仅用其标识与 DeepSeek 服务的兼容性，与 DeepSeek 官方无隶属关系。

## Lucide 图标

Android 客户端输入卡「添加附件」的 circle-plus 图标来自 [Lucide](https://lucide.dev/icons/)：
24×24 视口、2px 描边的原始 SVG 被原样转成 `android/app/src/main/res/drawable/ic_add_circle.xml`，
并在 `docs/android/mockups/screens/chat-*.html` 里以内联 `i-add-circle` 符号复用。

- Lucide 以 [ISC](https://github.com/lucide-icons/lucide/blob/main/LICENSE) 发布，版权归 Lucide Contributors。
- 只取了 shape 路径，未引入它的图标包或字体。

## Electron / Chromium

桌面端安装包分发 Electron 运行时与 Chromium；包内已随附 `LICENSE.electron.txt` 与 `LICENSES.chromium.html`，本节只做汇总，完整文本以包内文件为准。

- Electron：MIT，版权归 Electron contributors（OpenJS Foundation）；许可证文本见 [Electron 的 LICENSE](https://github.com/electron/electron/blob/main/LICENSE)。
- Chromium：BSD 3-Clause，版权归 The Chromium Authors；许可证文本见 [Chromium 的 LICENSE 页面](https://www.chromium.org/developers/how-tos/license/)。

## DM Sans

`src/assets/fonts/DMSans-700.woff2` 用于 `Deepseek` 字标，来自
[Google Fonts 的 DM Sans](https://fonts.google.com/specimen/DM+Sans)。

- Copyright 2014 The DM Sans Project Authors。
- 以 [SIL Open Font License 1.1](https://openfontlicense.org/) 发布；许可证全文见 `src/assets/fonts/OFL.txt`，构建后也会复制为 `DMSans-OFL.txt`。
- 官方 DeepSeek 字标是定制字形，不能公开使用；这里用官方界面字体 DM Sans 做近似，并把首字母改为大写 `D`。

## Prism4j / Prism.js

Android 客户端的代码块语法高亮用 [Prism4j](https://github.com/noties/Prism4j)（Prism.js 的 Java 移植）。
依赖的是 Telegram 客户端 Nekogram 作者的维护分支 [`app.nekogram:prism4j`](https://github.com/tehcneko/prism4j)：
原版只有解析器，这个分支把 31 种语法包与 `DefaultGrammarLocator` 一起发布到 Maven Central。

- Prism4j 由 Dimitry Ivanov 以 [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) 发布；该分支同样声明 Apache-2.0。
- 语法定义移植自 [Prism.js](https://github.com/PrismJS/prism)（MIT）。
- 语法版本比 Web 端用的 Prism 1.30 旧，两端 token 分类允许有差异，见 `docs/android-render.md` §8。

## JLaTeXMath / JLaTeXMath for Android

Android 端的数学公式由 [`ru.noties:jlatexmath-android:0.2.0`](https://github.com/noties/jlatexmath-android) 渲染：它是 [JLaTeXMath](https://github.com/opencollab/jlatexmath)（Copyright 2009-2011 Calixte Denizet 等）的 Android 移植，TeX 字体与符号配置随 AAR 打包，无需联网。

- JLaTeXMath 以 [GPL-2.0](https://www.gnu.org/licenses/old-licenses/gpl-2.0.html) 发布，并附「链接例外」：允许把库与独立模块链接、按自选许可分发可执行产物。本项目（MIT）据此链接使用，未修改库本身。
- 移植版由 Dimitry Ivanov 维护，同样声明 GPL-2.0 + 链接例外；许可证全文见依赖包内的 `LICENSE`。

## Mermaid

Android 端的 Mermaid 图由 `android/app/src/main/assets/mermaid/mermaid.min.js`（Mermaid 11.10.1）在离屏 WebView 内渲染，再光栅化成 PNG 显示。

- Mermaid 以 [MIT](https://github.com/mermaid-js/mermaid/blob/develop/LICENSE) 发布；该 bundle 同时包含其上游依赖（dagre、d3 等）的 MIT / Apache-2.0 代码，完整清单以 `android/app/src/main/assets/mermaid/LICENSE.txt` 与 Mermaid 的依赖声明为准。
- `mermaid.min.js` 原样拷贝自 Web 前端的 `mermaid@11.10.1` 依赖，未做修改。
