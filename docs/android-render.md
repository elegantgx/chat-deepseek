# Android 聊天渲染

> 本文钉死 Android 端「内容怎么画」。产品形态与通道分工见 `docs/android-product.md`，
> 本地控制面见 `docs/ipc.md`。
> 当前状态：**第 2–5 步（Markdown 排版、代码高亮、数学、Mermaid）都已真机走通；第 6 步（流式呈现）未做**。
> 数据侧已就绪：`stream/`（SSE 分帧与事件映射）、`reply/`（增量归并、收尾、续写资格）、
> `state/`（发送/停止/重新生成）、`model/`（消息、块、引用、附件）。
> 界面侧 11/37 已有聊天正文（`ui/screens/chat/`，2026-12-01 真机走通），
> 正文由 `render/` 用 commonmark-java 0.24 解析 + 自写 AST 遍历、HaliLib `1.0.0-alpha03`
> 排版（2026-12-01 真机走通），代码块由 Prism4j 分词 + 自绘外壳（语言角标/复制/主题配色）。
> **版本钉死的理由**：alpha03 是 Kotlin 2.0.21 编译的，alpha04 起改用 Kotlin 2.3，接不进本项目；
> commonmark 0.24 是 `SourceSpan.inputIndex` 的最低版本（抽原文要用）；Prism4j 用
> `app.nekogram:prism4j:2.1.1`（为什么不选原版与 `dev.snipme:highlights` 见 §4 决定 6）。
> 数学依赖 `ru.noties:jlatexmath-android:0.2.0`（GPL-2.0 + 链接例外，字体与配置随 AAR），
> Mermaid 用打包进 assets 的 `mermaid.min.js`（11.10.1，MIT）+ 离屏 WebView 出 PNG；
> 相机资源还没进 catalog。从 §11 第 6 步继续。

## 1. 一句话

正文与代码块用 Compose 原生文本排版；数学公式用 JLaTeXMath 原生排版；Mermaid 用**离屏 WebView 出 PNG**；
**流式期间只画纯文本，定稿后整篇排版一次**。任何情况下都不把整条消息渲染成位图。

## 2. 依据：三个参照系

2026-11 对三家官方 App 的安装包做了结构侦察（只看文件清单、类名、字符串与资源名），
以及 `src/`（上游开源 Web 客户端）的既有实现。侦察用的安装包**已从工作区移除**，
仓库里不留任何官方包内容；**不复用任何代码或资源**。

| | 正文 / 代码块 | 数学 | Mermaid |
| --- | --- | --- | --- |
| DeepSeek | Compose 自写 markdown 解析与渲染 | JLaTeXMath 原生 | 隐藏 WebView → canvas `toDataURL` |
| Anthropic | commonmark-java + HaliLib | 自研原生排版 | artifact 沙箱 WebView（不进正文） |
| OpenAI | commonmark-java + HaliLib（KMP） | 自研原生 + KaTeX/WebView 兜底 | WebView |
| `src/`（Web） | micromark/mdast 自绘 | KaTeX | mermaid.js |

三条共同结论，构成本文的硬约束：

1. **没有一家把正文渲染成位图。** 文字要能选择、能重排、能被无障碍朗读。
2. **数学三家都走原生排版。** 行内公式混在句子里，每次往返一个浏览器引擎不成立。
3. **只有图走 WebView。** 图本来就不可选中、不可重排，位图零损失，还能白拿参考实现的效果。

## 3. 分档

| 内容 | 渲染方式 | 结果形态 | 可选中 |
| --- | --- | --- | --- |
| 段落、标题、列表、引用、表格 | Compose 原生文本 | 文本 | 是 |
| 代码块 | Compose 原生文本 + 高亮 | 文本 | 是 |
| 行内公式 | JLaTeXMath | 位图（内嵌文本流） | 否 |
| 块级公式 | JLaTeXMath | 位图 | 否 |
| Mermaid | 离屏 WebView → PNG | 位图 | 否 |
| 图片、附件 | 原生图片组件 | 位图 | — |

## 4. 七条决定

1. **UI 栈：Compose。** 三家一致；`src/` 的视觉规范靠设计稿映射，不靠同一份代码。
2. **Markdown 解析：commonmark-java。** 解析器是自己写就一定会写错的那部分，用库。
3. **Markdown 渲染：HaliLib 的 `richtext-ui` 原语 + 自写 AST 遍历。**
   HaliLib 自带渲染器只有约 170 行分派，真正值钱的是它的 `RichTextString`、`withFormat`、
   `InlineContent`、表格与列表。遍历自己写，才能加自定义节点、才能按块给稳定 key。
   **不直接吃它的整套渲染器**：那等于加节点必须改它源码（即 fork）；OpenAI 与 Anthropic
   实际就是这么做的（它们的包里出现了上游没有的 `TooManyEmptyTableCells`、`DrawsMoreThanWritten`）。
   保留「必要时薄 fork」的权力，但不把 fork 当默认。
4. **数学：JLaTeXMath + 失败枚举 + 源码降级。** 依赖 `ru.noties:jlatexmath-android:0.2.0`
   （opencollab/jlatexmath 的 Android 移植，GPL-2.0 + 链接例外，字体与 TeX 配置随 AAR 打包、
   init provider 自动初始化），解析走 commonmark 0.24 的扩展点，细节见 §6。
5. **Mermaid：隐藏 WebView 出 PNG。** generator 页面与 `mermaid.min.js`（11.10.1，MIT）
   打包进 assets，页面里 SVG → canvas → `toDataURL` → base64 PNG 经 JS 桥回传原生，细节见 §7。
6. **代码高亮：Prism4j（`app.nekogram:prism4j:2.1.1`），白名单 + 未知语言纯文本。**
   原计划是「Prism4j 或 `dev.snipme:highlights` 二选一」：`highlights` 只有 18 种语言、
   颜色只分 6 类、没有 HTML/CSS/JSON/YAML/SQL，且 KMP 没有 Android 构件；原版
   `io.noties:prism4j` 只有解析器，语法要用 kapt 生成器生成（生成器依赖
   google-java-format 1.6，在 JDK 21 下跑不起来）。Nekogram 作者的维护分支把 31 种语法与
   `DefaultGrammarLocator` 一起编进了 jar（Apache-2.0，纯 Java 8，无额外依赖），
   token 类型与 Web 的 Prism 同构，配色能照 `highlight.css` 直接搬。
   代价：第三方维护分支、语法版本比 Web 的 Prism 1.30 旧；**缺 TypeScript/Rust/Ruby/PHP/
   TOML/Docker/GraphQL/Mermaid 等语法**，这些按纯文本显示。语言别名（`sh`/`py`/`md`…）
   与大小写不敏感在 `CodeHighlighter` 里补，差异记进 §8。不自建二进制语法表。
7. **流式：纯文本预览 + 定稿切换。** 见 §5。

## 5. 流式协议

两个状态，没有第三种：

```text
streaming  纯文本逐段追加（不解析 markdown、不排版公式、不画图）
   │       新到区间淡入；气泡保底高度；平滑跟随滚动；更新防抖
   ▼
settled    解析一次 → 块列表（带源偏移 key）→ 完整渲染
```

为什么不在流式过程中解析 markdown：

- 手机端每次重排都是整篇文本重新测量，代价远高于桌面浏览器；
- 中途会出现「半截表格 / 未闭合围栏 / 半个公式」这类中间态，全是视觉故障；
- 三家官方都把它当独立状态处理（DeepSeek 的流式预览走的是纯文本渲染器），
  上游 DSH 的 Web 实现也是「流式一份文法、定稿一份文法」。

**因此不做增量冻结解析器。** 流式阶段没有 markdown 参与，定稿只解析一次；
只有在「定稿后重新生成」时才会再跑一次，那时一次就够。

与 `src/` 的差异（已知、可接受）：Web 端在流式过程中就用
`useThrottleMarkdownRender`（按上次渲染耗时 ×2 节流，上限 2 秒）渲染 markdown；
Android 端改用纯文本。两者最终定稿结果必须一致，中间过程允许不同。

### 5.1 协议事实（真机实测，2026-11-27）

实现落在 `data/stream/`：`SseDecoder`（分帧）、`StreamEventParser`（`parseEvent.ts` 的映射）、
`StreamClient`（`POST /api/v1/stream` → `Flow<StreamEvent>`）。与 `src/` 的差异只有两处，都是有意的：
1. **切行交给 okio**，不支持裸 `\r` 换行（服务端是 Go 的 SSE 写入器，只发 `\n\n`）；
2. `server_tool_use` / `web_*_result` / `tool_use` 不逐字段校验，原样装进 `ContentBlock.Opaque`
   ——这一阶段没有消费者，现在校验等于猜来源卡需要什么。

`/api/v1/stream` 是把上游 Anthropic 方言 SSE 原样透传（`internal/server/stream.go` 只做字节泵），
客户端侧要照 `src/services/api/parseEvent.ts` 的语义解析。真机上观测到的序列：

```text
message_start → content_block_start → ping → content_block_delta … → content_block_stop → message_delta → message_stop
```

由此定几条实现约束：

- **未知事件一律忽略**，不是错误。`ping` 是保活事件，浏览器侧同样直接丢弃。
- 收尾以 `message_stop` 为准；`message_delta.delta.stop_reason` 与 `usage` 在这之前到达。
- **先看 `Content-Type` 再决定怎么读**：Key 缺失、额度不足、上游 4xx 都会在开流前以普通 JSON 返回
  （`{"error":{"code","message"}}`），此时响应体不是事件流，不能进 SSE 解析。
- 首事件实测约 400ms 到达；不能用「等整包读完」的读法，否则流式感会全部丢失。

## 6. 数学

- 渲染器：JLaTeXMath（与 DeepSeek 同路），字体资源按需打包。
- 分隔符与 `src/` 对齐：`$…$`、`$$…$$`、`\(…\)`、`\[…\]`。
  上游用的是 `micromark-extension-llm-math`（`singleDollarTextMath: true`），
  **实现前必须先写一组对照用例把实际支持的写法固定下来**，不能凭印象。
- 失败语义（任何一种都不许留白）：
  - 解析失败、未知环境、未定义命令 → 显示**源码文本**，附一行轻提示；
  - **块级**公式超过气泡宽度 → **横向滚动**（不换行、不缩字；横向手势不干扰外层纵向滚动）；
    **行内**公式混在文本流里没法单独滚动，超宽只能显示源码；单边超过 4096px 的极端宽图也显示源码；
  - 失败原因用枚举上报（对齐 OpenAI 的做法：`tex_parse_error` / `empty_expression` /
    `layout_error` / `too_large` / `renderer_unavailable`），便于定位而不是一句「渲染失败」。
- **v1 不做**：行内公式跨行拆分、自研排版引擎。Anthropic 做到了按行拆段绘制，
  代价是那套失败枚举背后的工程量；我们明确接受「行内公式不换行」这个缺口，写在这里以免被当成 bug。
- **已落地并真机走通（2026-12-01）**：依赖 `ru.noties:jlatexmath-android:0.2.0`；
  解析走 commonmark 0.24 的 `InlineContentParserFactory` / `BlockParserFactory` 两个扩展点，
  语义用 JS 探针逐条对照过 Web 的 `micromark-extension-llm-math`（单美元规则、转义、跨行、
  padding 裁剪、`$$a$$` 单行算行内、4 空格缩进在 Android 仍是代码块等，34 条解析单测）。
  渲染：`TeXFormula.createTeXIcon` + `AndroidGraphics2D` 直接画 ARGB 位图（行内 text 样式、
  块级 display 样式，字号 = 正文字号 × 1.05）；进程级 LruCache（8MB）键为
  「源码 | 字号 | 颜色 | 行内/块级」。
  行内嵌进 HaliLib 文本流：占位盒只预留**基线以上**高度（`PlaceholderVerticalAlign.AboveBaseline`），
  深度画到盒外以换取精确基线对齐；真机若发现深度被裁/压行，把 `MathViews.kt` 的
  `INLINE_RESERVE_ONLY_ABOVE_BASELINE` 改成 `false` 即退回保守方案（整体抬高一个 depth）。
  块级超宽改为横向滚动（`horizontalScroll`，渲染器不再把它当失败）；行内超宽仍降级源码。
  失败枚举与提示文案在 `render/math/MathFailure.kt`；**行内失败只显示源码、不插提示**——
  句子中间塞「公式渲染失败」比源码更吵，Web 的 KaTeX 回退同样只显示源码；块级才带一行轻提示。
- **已知差异/缺口**：JLaTeXMath 命令集 ≠ KaTeX（`\ce{}` 等 mhchem 命令走源码降级，两端需人眼对照）；
  标题/引用里的公式按正文字号排（Web 继承标题字号）；行内「超宽」判定用的是整列宽度，
  嵌套在表格/引用里的超宽行内公式可能溢出；公式在组合期同步排版（首次含 JLaTeXMath 字体加载），
  未做后台线程/占位。

## 7. Mermaid

管线（参照 DeepSeek，但要抄的是技术路径而不是代码）：

```text
markdown ▸ ```mermaid 围栏
   → 隐藏 WebView（不 attach 到视图树）加载自有 generator 页面（本地 assets）
   → mermaid.js 渲染出 <svg>
   → canvas 光栅化 → toDataURL() → base64 PNG
   → JS 桥回传 → 原生 Image 显示
```

硬要点：

- **不用 `WebView.draw()` 截图**。未 attach 的 WebView 在部分 OEM 上会出空白；
  走 canvas `toDataURL()` 完全不依赖窗口合成。
- 分辨率按 `viewBox` 实际尺寸与显示宽度算，单边上限 4000px。
- 这个 WebView **必须断网**：`shouldInterceptRequest` 除自家 assets 外一律返回空响，
  只开 JS。Mermaid 源码来自模型，属于不可信输入。
- `securityLevel: 'strict'`、`suppressErrorRendering: true`；对 `<img>/<image>` 标签做转义，
  与 `src/services/markdown/mermaid.ts` 的 `sanitizeMermaid` 行为一致。
- 缓存键：`hash(源码, 主题, 显示宽度, 密度, 渲染器版本)`；磁盘 PNG + 内存有界缓存。
- **尺寸预留**：先占位再填图，否则图下来时整段文字会跳。
- 失败：直接显示原代码块 + 「图表渲染失败」小字（源码本来就在代码块里，不需要再点开）。
- **已落地并真机走通（2026-12-01）**：`android/app/src/main/assets/mermaid/` 放 generator 页面与
  `mermaid.min.js`（11.10.1，MIT，2.6MB，完全离线、无 CDN）；`render/mermaid/` 是 Kotlin 侧
  （进程级引擎 + 串行队列 + `addJavascriptInterface` 回传；页面加载 10s / 单次调用 15s 超时）。
  协议：`prepare(id, code, theme)` 回 SVG 内容尺寸 → 原生算 canvas 像素 →
  `rasterize(id, w, h)` 回 base64 PNG → `BitmapFactory` → Compose `Image`。
  缓存：内存 24MB（按像素字节）+ 磁盘 64MB（`cacheDir/mermaid`），键 =
  hash(源码, 主题, 宽度px, 密度, 渲染器版本)；渲染中按行数占位（160–420dp）；
  失败会记住 cacheKey，滚动回来不再反复拉 WebView。
  WebView 只放行 `file:///android_asset/mermaid/`，`blockNetworkLoads` + `blockNetworkImage` 双保险，
  禁止 `WebView.draw()`。
- **已知风险**：`mermaid.min.js` 用了现代语法（约 Chromium 85+），老 WebView 会加载失败并降级成
  代码块（图永远不出，但不会崩，也不会卡）；离屏 WebView 在个别 OEM 的兼容性待真机确认；
  CJK 字体走系统 fallback，与 Web 观感可能有差异；极窄很高的图按 4000px 上限整体缩小，会比 Web 略小；
  渲染结果 PNG 落在 App 私有缓存（系统可清，源码内容以位图形式短暂落盘）。

## 8. 与 `src/` 的行为对齐

Android 渲染器必须复刻 Web 端的既有行为，包括它的「怪癖」——两端不一致比难看更难查：

| 行为 | 要求 |
| --- | --- |
| `codeIndented` | 关闭（有前导空格的列表会被它吃掉） |
| 删除线 `~~x~~` | 不渲染删除线，保留 `~` 定界符原样 |
| 脚注、引用式链接/图片、链接定义 | 显示原始 markdown 文本 |
| `[citation:N]` | 解析为角标；来源不存在则整段删除 |
| 原始 HTML | 当字面文本，不进入视图树 |
| 链接 | 只放行 http/https；没写协议补 `https://`；解析失败只留文字 |
| `mailto:` | **Android 可点**（这是主动分叉：Web 端只显示文字，手机上点了直接写信） |
| `#页内锚点` | 只显示文字，不可点 |
| Markdown 图片 | 渲染成指向图片地址的链接文字，不内嵌 |
| CJK 粗体 | `**注意。**后面接着写` 必须闭合（CommonMark 默认闭合不了，需自行处理；`src/` 目前也缺这条） |
| 裸 URL 自动链接 | `https://…` 会自动成链接；`www.…` 不会（commonmark 的 autolink 扩展不识别，Web 的 GFM 会）。已知差异 |
| 代码块高亮 | 只高亮 Prism4j 有语法包的语言（31 种 + 别名）；语言名**大小写不敏感**（Web 区分大小写，主动放宽）；未知语言按纯文本。Web 白名单里的 TypeScript/Rust/Ruby/PHP/TOML/Docker/GraphQL 等 Android 端没有语法包，按纯文本 |
| 代码块外壳 | 语言角标显示围栏原文（`infostring`，可能为空），右侧「复制 / 已复制」；背景、圆角、字号照 `src/app/theme.css` 的 `markdown-code-block`，配色照 `highlight.css` 的 One Light / Night Owl |
| token 配色 | 按 Web 的两张主题表映射；个别嵌套 CSS 规则（如 `.token.string .token.url-link`）与 Markdown 专属规则未逐条复刻，未知 token 继承外层或正文色 |
| 数学分隔符 | 与 Web 同一套 micromark 语义：`$…$`、`$$…$$`、`\(…\)`、`\[…\]`；单美元规则、转义、跨行、padding 裁剪逐条对照过（34 条解析单测） |
| 数学失败/超宽 | 块级真失败（空/解析失败/排版失败/宽于 4096px）：源码 + 一行轻提示；块级超宽（放不下但未到上限）：**横向滚动**，不换行不缩字；行内：只显示源码（不插提示；Web 的 KaTeX 回退同样只显示源码，§6 的「附一行轻提示」按行内不适用） |
| Mermaid | 源码 sanitize（`<img>/<image>` 转义）与主题（dark/default）照 Web，渲染器同为 mermaid 11.10.1；但输出是位图，不可选、不参与文本重排 |

验收方式：**先用真机对照 + 这张行为表**。共享 golden 语料（Markdown 输入 + 期望结构）
**暂缓**——先写测试容易为了迎合测试改动实现，等文档稳定、渲染器成型后再补；
语料是外部文件，那时补不影响任何已写的代码。

## 9. 明确不做

- 正文或整条消息渲染成位图（含「离屏管线当整屏渲染核心」）。
- 直接用 HaliLib 整套渲染器（等于默认 fork）。
- 增量冻结 markdown 解析。
- 自研 LaTeX 排版引擎、行内公式跨行拆分。
- Android 端引入 KaTeX（KaTeX 只服务浏览器端）。
- 内联 Mermaid（v1 仅块级）。
- 暂时不做渲染 golden 语料（见 §8 的验收方式）。
- 复制任何官方 App 的代码与资源：字体、JS bundle 一律取上游开源来源。

## 10. 风险与待验证

1. **HaliLib 是 alpha**（作者自述 *very experimental, roadmap is unclear*，最新 `1.0.0-alpha05`）。
   本项目钉 `alpha03`：alpha04 起改用 Kotlin 2.3 编译，与项目的 Kotlin 2.0.21 不兼容；
   升级 HaliLib 之前先评估整条 Kotlin/Compose 工具链。最坏情况是薄 fork，影响范围限于渲染层。
   2026-12-01 真机验证 alpha03 与项目的 Compose 1.7.6 运行兼容（排版/表格/链接正常）。
2. **JLaTeXMath 的排版质量与行内基线对齐**要在真机上对照，不能只看编译通过。
3. **离屏 WebView** 的冷启动、内存与主题切换要实测（`toDataURL` 路径本身风险低）。
4. **行内公式是位图，会切断原生文本选择**：v1 接受「公式不可选、复制取源码」；
   DeepSeek 为此自建了一整套跨块选择系统，我们不在 v1 付这个代价。
5. **体积**：mermaid.js 打包约 2.6MB（参照 Android 端），JLaTeXMath 字体是否全量需要称重。
6. **两套实现会分叉**：golden 语料延后，意味着网页端与 Android 端的行为差异只能靠人眼发现。
   改 `src/services/markdown/` 或 `src/components/markdown/` 时要顺手在真机上对一次。
7. **代码高亮依赖的是第三方维护分支**（`app.nekogram:prism4j:2.1.1`，2023 年后无更新）。
   语法包比 Web 的 Prism 1.30 旧，个别 token 分类可能不同、少数语言缺失；JVM 单测只能钉住
   「区间铺满原文」这类结构问题，颜色与观感差异要靠真机对照。换库之前先看 §4 决定 6。
8. **公式在组合期同步排版**：首次出现的公式（含 JLaTeXMath 首次字体加载）会占住组合线程，
   一屏多公式时有一次性卡顿风险；LruCache 命中后不再付这个成本。若真机明显，再挪后台 + 占位。
9. **JLaTeXMath 命令集 ≠ KaTeX**：`\ce{}`（mhchem）与部分新命令走源码降级，两端差异只能人眼对照；
   行内基线对齐用的是「只预留基线以上高度」的方案，真机若裁掉深度要切回保守方案（见 §6）。
10. **离屏 WebView 的 OEM 差异**：不 attach 的 WebView + canvas `toDataURL` 在个别 ROM 上可能出空白，
   已用 `onRenderProcessGone` 与超时降级兜住（不会崩）；WebView 内核过旧时 Mermaid 永远降级成代码块。

## 11. 实现顺序（只定形状，不排期）

1. 消息区骨架：块列表 + 定稿渲染入口（先用纯文本，跑通数据流）
   —— **2026-12-01 已落地并真机走通**（`ui/screens/chat/`：真消息列表、按会话草稿、
   发送/停止、跟随滚动、保存失败横幅）。
2. commonmark-java 接入 + AST 遍历 + 行为对齐表
   —— **2026-12-01 已落地并真机走通**（`render/`：commonmark 0.24 + 自写遍历 +
   HaliLib alpha03；18 条行为对齐单测与 5 条引用编号单测）
3. 代码高亮
   —— **2026-12-01 已落地并真机走通**（`render/CodeHighlight.kt` 分词 +
   `render/CodeBlockView.kt` 自绘代码块；7 条 JVM 单测钉住「区间铺满原文、别名、未知语言纯文本」；
   真机验过多语言高亮、语言角标、复制、深浅色跟随、未知语言纯文本）
4. 数学（JLaTeXMath）与失败降级
   —— **2026-12-01 已落地并真机走通**（依赖 jlatexmath-android 0.2.0；`render/math/` 5 个文件 +
   34 条解析单测 + 9 条失败分类单测；真机验过行内基线、块级居中、超宽横向滚动与失败降级）
5. Mermaid 离屏管线
   —— **2026-12-01 已落地并真机走通**（`assets/mermaid/` + `render/mermaid/` 8 个文件 +
   41 条纯逻辑单测；真机验过 flowchart/sequence、深浅色、失败降级与缓存命中）
6. 流式呈现（淡入、保底高度、平滑滚动、防抖）

> 已知缺口（2026-12-01 真机发现）：边想边搜时服务端会下发「思考 → 搜索 → 思考」的块序列，
> 定稿后本文的渲染只画思考与正文，不画工具步骤，于是两段「已思考」之间空空的，看起来像断开的思考。
> Web 端在 steps 里把搜索步骤画在中间，所以连贯。Android 的「思考合并 + 搜索步骤/来源」
> 随 42/视觉阶段一起做（这些状态还没有稿）。
