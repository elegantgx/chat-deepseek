# Android 聊天渲染

> 本文钉死 Android 端「内容怎么画」。产品形态见 `docs/android-product.md`，本地控制面见 `docs/ipc.md`；七步已全部落地并真机走通，流式为「连续纯文本尾巴 + 节流前缀格式化 + 轻量档」，定稿完整排版，仅「新到文字淡入」未做。

## 1. 一句话

正文与代码块用 Compose 原生文本排版；数学公式用 JLaTeXMath 原生排版；Mermaid 用**离屏 WebView 出 PNG**；**流式期间文字连续按纯文本追加，按 120/150/200ms 的节拍只把前缀全量重解析、按轻量档排版，定稿后完整排版一次**。任何情况下都不把整条消息渲染成位图。

## 2. 依据：三条硬约束

对照官方 App 与 `src/` 的实现路线，得到三条硬约束（**不复用任何代码或资源**）：**没有一家把正文渲染成位图**（文字要能选择、重排、无障碍朗读）；**数学都走原生排版**（行内公式混在句子里，每次往返浏览器引擎不成立）；**只有图走 WebView**（图本不可选中、位图零损失）。

## 3. 分档

| 内容 | 渲染方式 | 结果形态 | 可选中 |
| --- | --- | --- | --- |
| 段落、标题、列表、引用、表格 | Compose 原生文本 | 文本 | 是 |
| 代码块 | Compose 原生文本 + 高亮 | 文本 | 是 |
| 行内 / 块级公式 | JLaTeXMath | 位图（行内嵌文本流） | 否 |
| Mermaid | 离屏 WebView → PNG | 位图 | 否 |
| 图片、附件 | 原生图片组件 | 位图 | — |

## 4. 七条决定

1. **UI 栈：Compose。** 三家一致；视觉靠设计稿映射，不靠同一份代码。
2. **Markdown 解析：commonmark-java 0.24。** 解析器自己写一定会写错，用库；0.24 是能用 `SourceSpan.inputIndex` 抽原文的最低版本。
3. **Markdown 渲染：HaliLib `richtext-ui` 原语 + 自写 AST 遍历。** 值钱的是 `RichTextString`、`withFormat`、`InlineContent`、表格与列表；遍历自己写才能加自定义节点、按块给稳定 key；**不直接吃整套渲染器**（那等于加节点必须 fork），保留「必要时薄 fork」的权力。
4. **数学：JLaTeXMath + 失败枚举 + 源码降级。** `ru.noties:jlatexmath-android:0.2.0`（opencollab 的 Android 移植，GPL-2.0 + 链接例外，字体与 TeX 配置随 AAR），解析走 commonmark 0.24 扩展点，见 §6。
5. **Mermaid：隐藏 WebView 出 PNG。** generator 页面与 `mermaid.min.js`（11.10.1，MIT）打包进 assets，SVG → canvas → `toDataURL` → base64 PNG 经 JS 桥回传，见 §7。
6. **代码高亮：Prism4j（`app.nekogram:prism4j:2.1.1`），白名单 + 未知语言纯文本。** KMP 的 `highlights` 语言太少、无 Android 构件；原版 `io.noties:prism4j` 语法靠 kapt 生成、JDK 21 下跑不起来。Nekogram 分支把 31 种语法与 `DefaultGrammarLocator` 编进 jar（Apache-2.0，纯 Java 8），token 类型与 Web 的 Prism 同构、配色能照 `highlight.css` 搬。代价：第三方维护分支、语法比 Web 的 Prism 1.30 旧，**缺 TypeScript/Rust/Ruby/PHP/TOML/Docker/GraphQL 等**（按纯文本显示）；别名与大小写不敏感在 `CodeHighlighter` 补，差异记进 §8；不自建二进制语法表。
7. **流式：连续纯文本 + 定帧格式化 + 定稿增强。** 见 §5。

## 5. 流式呈现

```text
streaming  文字每个增量按纯文本追加 → 紧随最后一个块（不解析 markdown）
   │       按 streamRenderIntervalMs 节拍（120ms 起，6k/12k 字放宽到 150/200ms）
   │       把「上一拍之前的前缀」全量重解析、每块一个 RichText → 轻量档排版
   │       停止/出错/正常结束时立即切最新（不等下一拍）
   ▼
settled    最终全文解析一次 → 完整渲染（高亮、公式位图、Mermaid 出图、引用角标）
```

1. **文字连续、格式化定帧。** 文字每个增量都追加，只有「把前缀解析成 Markdown 并排版」按节拍做；节拍按长度分档，不做逐次耗时测量（60Hz/120Hz 设备上「每 N 帧」差一倍，掉帧还会漂移）。`streamRenderIntervalMs` 有单测。
2. **尾巴紧贴最后一块，但不并进模型。** 并进最后一块会让列表/表格每个增量整块重排（真机表现为拍点闪烁）；尾巴是独立纯文本、紧接最后一块且不加段距，拍点并入前缀后消失。**流式只降级重节点**：代码块不高亮、公式显示源码、Mermaid 按代码块，定稿再换完整实现（半截公式/图的每个中间态都是新缓存键，重做既浪费又污染缓存）。
3. **流式正文按块渲染、不套整段 `RichText`。** 整段塞进一个 `RichText` 时前面的块会丢（真机录屏：2215 字只画出最后约 300 字）；现在每块一个 `MarkdownBlock`，尾巴是最后一块下面的独立纯文本；`MdBlock`/`MdInline` 标 `@Immutable`，内容相等的块 Compose 直接跳过，定稿仍走整段 `MarkdownText`。**不套 `BoxWithConstraints`**：它是子组合布局、内容在测量阶段才组合，状态更新会晚一帧；正文列宽由 `AssistantBody` 用 `onSizeChanged` 量一次传给 `MarkdownText`。
4. **流式中不插引用角标**：尾巴是纯文本，角标插在前缀末尾会随新文字来回跳；定稿一次插好。**不做增量冻结解析器**；半截标记（`*标题`、未闭合围栏、`$x^2`）在尾巴里保持字面，并入前缀的那一拍若仍未闭合，下一拍自愈。
5. **正文超过 20k 字符时流式退回纯文本**（`STREAMING_MARKDOWN_MAX_CHARS`），定稿仍完整排版。**为什么节流**：纯解析成本低（commonmark 0.24 实测 1KB 0.6ms、10KB 2ms、50KB 5ms，桌面 JVM），真正贵的是 Compose 整篇重排与 Prism4j/JLaTeXMath/WebView；与 `src/` 的差异（两端都节流格式化，Android 额外把尾巴保持纯文本、降级重节点）已知、可接受，最终定稿结果必须一致。

### 5.1 协议事实（真机实测）

实现落在 `data/stream/`：`SseDecoder`（分帧）、`StreamEventParser`（`parseEvent.ts` 的映射）、`StreamClient`（`POST /api/v1/stream` → `Flow<StreamEvent>`）。与 `src/` 的差异只有两处，都是有意：**切行交给 okio**（不支持裸 `\r`，服务端只发 `\n\n`）；`server_tool_use` / `web_*_result` / `tool_use` 不逐字段校验，原样装进 `ContentBlock.Opaque`。

- `/api/v1/stream` 把上游 Anthropic 方言 SSE 原样透传（`internal/server/stream.go` 只做字节泵）；真机序列为 `message_start → content_block_start → ping → content_block_delta … → content_block_stop → message_delta → message_stop`。**未知事件一律忽略**，不是错误；收尾以 `message_stop` 为准，`stop_reason` 与 `usage` 在它之前到达。
- **先看 `Content-Type` 再决定怎么读**：Key 缺失、额度不足、上游 4xx 都会在开流前以普通 JSON 返回（`{"error":{"code","message"}}`），此时响应体不是事件流；首事件实测约 400ms 到达，不能用「等整包读完」的读法。

### 5.2 气泡的其它状态

六张中间态稿在 `docs/android/mockups/screens/`（`chat-main-thinking`、`chat-main-thinking-open`、`chat-main-streaming`、`chat-main-files`、`chat-main-stopped`、`chat-main-reply-failed`），**不是新路由**，是 37 在同一条数据上的样子；判据以本节为准。

- **思考折叠**：思考进行中折叠条展开，正文放进**固定 5 行高（110dp）窗口**、自动跟到最新、用户上滑后不抢；段间距归零、高度是行的整数倍，加 10dp 顶边渐隐；右侧竖向双箭头，点它或点窗口切全文。**正文开始到达时自动收起**为「已思考（用时 N 秒）」，之后不再自动展开；用户手动点过折叠后以用户为准（状态按消息 id 记在界面层，不进会话 JSON）。用时 = 各 `thinking` 块 `elapsedSeconds` 之和，缺它用 `startedAt`/`endedAt`，至少 1 秒；没有正文就停止的回复用「已停止思考」。
- **等待首字**：无思考、无正文、流式中——三个点（照 Web），不另写「正在回复…」。**分支 `n / m`**：同一父节点有多条兄弟时才出现（`ids.length <= 1` 不画）；单版本时底部只留复制/朗读/重新生成一行。**短会话贴顶**：只有一条问答时内容贴顶，`LazyColumn` 天然如此，不要为「填满」加底部分隔。
- **回复收尾**：失败只给一行红色提示（14/22、警告图标、`error.message` 原文），底部操作行照常；停止是弱化的「已停止生成」+ outlined「继续生成」（只对可续写回复出现）。上传失败（`error.kind == "upload"` 且 `retryable != false`）在提示下方再给 outlined「重试」，重新上传原件后接着生成；其它失败不给这个入口。401 与 Key 失效走统一语义（401 推登录页），不在气泡里造第二套错误分类。
- **38 长按菜单与编辑消息**：浮卡锚在手指位置（优先右下方，放不下自动往回收），不固定右下；用户消息（有正文）给复制 / 选择文本 / 编辑消息；助手回复给复制 / 选择文本 / 朗读 / 重新生成（定稿）。「编辑消息」把正文填回输入卡并先清掉草稿里的待发附件（原消息附件随新分支沿用），输入卡内部顶部显示「编辑消息 + 取消」；发送走 `editMessage` 新建分支，切会话 / 新对话 / 导入历史都会取消编辑。
- **附件**：图片走 `GET /api/v1/files/<id>`（失败降级成文件行）、其它文件一行卡（图标 + 文件名 + 大小）、与气泡同列右对齐、文件名不进正文；输入卡待发附件上传中转圈 +「上传中…」、失败红边 +「上传失败 · 重试」、右上角移除、没传完发送键禁用（与 `prepare()` 同一判据）。尺寸/卡形以 `docs/android-visual.md` 与 `docs/android/mockups/` 定稿为准。

## 6. 数学

- 渲染器 JLaTeXMath（与 DeepSeek 同路），字体资源按需打包。分隔符与 `src/` 对齐：`$…$`、`$$…$$`、`\(…\)`、`\[…\]`；上游用 `micromark-extension-llm-math`（`singleDollarTextMath: true`），实际支持的写法由对照用例固定，不凭印象。
- 失败语义（任何一种都不许留白）：解析失败、未知环境、未定义命令 → 显示**源码文本**，块级附一行轻提示，行内只显示源码（Web 的 KaTeX 回退相同）；**块级**超宽 → 横向滚动（不换行、不缩字，横向手势不干扰外层纵向滚动），**行内**超宽只能显示源码；单边超过 4096px 的极端宽图也显示源码。失败原因用枚举上报（`tex_parse_error` / `empty_expression` / `layout_error` / `too_large` / `renderer_unavailable`）。
- 落地：解析走 commonmark 0.24 的 `InlineContentParserFactory` / `BlockParserFactory` 扩展点，语义用 JS 探针逐条对照 Web（单美元规则、转义、跨行、padding 裁剪、`$$a$$` 单行算行内、4 空格缩进仍是代码块等，34 条解析单测）；渲染用 `TeXFormula.createTeXIcon` + `AndroidGraphics2D` 画 ARGB 位图（行内 text 样式、块级 display、字号 = 正文 × 1.05），进程级 LruCache（8MB）键为「源码 | 字号 | 颜色 | 行内/块级」。行内嵌进 HaliLib 文本流：占位盒只预留**基线以上**高度（`PlaceholderVerticalAlign.AboveBaseline`），深度画到盒外换精确基线；真机若发现深度被裁/压行，把 `MathViews.kt` 的 `INLINE_RESERVE_ONLY_ABOVE_BASELINE` 改成 `false` 即退回保守方案。失败枚举与提示文案在 `render/math/MathFailure.kt`。
- 已知差异/缺口：JLaTeXMath 命令集 ≠ KaTeX（`\ce{}` 等 mhchem 命令走源码降级，需人眼对照）；标题/引用里的公式按正文字号排（Web 继承标题字号）；行内「超宽」判定用整列宽度，嵌套在表格/引用里可能溢出；公式在组合期同步排版（含首次字体加载），未做后台线程/占位。**v1 不做**：行内公式跨行拆分、自研排版引擎；明确接受「行内公式不换行」这个缺口，以免被当成 bug。

## 7. Mermaid

markdown 中的 `mermaid` 围栏 → 隐藏 WebView（不 attach 到视图树）加载自有 generator 页面（本地 assets）→ mermaid.js 渲染出 `<svg>` → canvas 光栅化 → `toDataURL()` → base64 PNG → JS 桥回传 → 原生 Image 显示。

- **不用 `WebView.draw()` 截图**：未 attach 的 WebView 在部分 OEM 上会出空白；走 canvas `toDataURL()` 不依赖窗口合成。分辨率按 `viewBox` 实际尺寸与显示宽度算，单边上限 4000px。
- **这个 WebView 必须断网**：`shouldInterceptRequest` 除自家 assets 与页面内联的 `data:`/`blob:` 外一律空响应，只开 JS（Mermaid 源码来自模型，属不可信输入）；`securityLevel: 'strict'`、`suppressErrorRendering: true`，对 `<img>/<image>` 做转义（与 `sanitizeMermaid` 一致）。**强制 `<text>` 标签**（`htmlLabels: false` + `flowchart.htmlLabels: false`）：strict 模式默认仍用 `<foreignObject>`，Android WebView 把 SVG 塞进 `<img>` 再光栅化时 foreignObject 里的 HTML 可能画不出来（整张空白）；改这一项必须同步升 `MermaidInfo.RENDERER_VERSION` 让旧缓存失效（当前 `png-2`）。
- **缓存与识别**：缓存键 `hash(源码, 主题, 显示宽度, 密度, 渲染器版本)`，内存 24MB + 磁盘 64MB（`cacheDir/mermaid`）；**尺寸预留**：先占位再填图，否则图下来时整段文字会跳；失败会记住 cacheKey，滚动回来不再反复拉 WebView。识别上显式 `mermaid` 围栏优先；无语言围栏/缩进代码的首行是 `flowchart`/`graph`（必须带方向）或 Mermaid 专属关键字时兜底识别，显式其它语言不抢；普通代码块不会因出现 `graph = ...` 被误判。
- **失败与落地**：显示原代码块 +「图表渲染失败」+「重试」；失败信息（failure/message/源码长度/宽度）写 logcat 的 `MermaidRenderer` tag；`WebViewUnavailable` 锁死整条管线，页面加载超时/单张失败不再毒化后续图。assets 放 generator 页面与 `mermaid.min.js`（11.10.1，MIT，2.6MB，完全离线）；`render/mermaid/` 是 Kotlin 侧（进程级引擎 + 串行队列 + `addJavascriptInterface` 回传；页面加载 10s / 单次调用 15s 超时）；协议 `prepare(id, code, theme)` 回 SVG 内容尺寸 → 原生算 canvas 像素 → `rasterize(id, w, h)` 回 base64 PNG。
- **已知风险**：`mermaid.min.js` 需约 Chromium 85+，老 WebView 会加载失败并降级成代码块；离屏 WebView 在个别 OEM 的兼容性待真机确认；CJK 字体走系统 fallback，与 Web 观感可能有差异；极窄很高的图按 4000px 上限整体缩小；PNG 落在 App 私有缓存（系统可清，源码以位图形式短暂落盘）。

## 8. 与 `src/` 的行为对齐

Android 必须复刻 Web 的既有行为，包括它的「怪癖」——两端不一致比难看更难查。

| 行为 | 要求 |
| --- | --- |
| `codeIndented` | 关闭（有前导空格的列表会被它吃掉） |
| 删除线 / 脚注 / 引用式链接与图片 / 链接定义 | 删除线不渲染、保留 `~` 定界符原样；脚注、引用式链接/图片、链接定义显示原始 markdown 文本 |
| `[citation:N]` | 解析为角标；来源不存在则整段删除。编号与 Web 的 `SourceRegistry` 一致（同 URL 只占一号、按搜索结果出现顺序）。**角标可点（A′）**：HaliLib 文本是 Compose `BasicText`（不是画布），角标用 `InlineContent` 画成稿子 `.cite` 的浅灰圆角徽标（15dp 高、4 圆角、10sp 等宽数字、抬到基线上方 5dp，整块可点），点击打开 42 且**只显示被点的那一条来源**；「N 个网页」入口才是完整 `sources` 总览。**相邻文本块按 Web 的 `joinTextBlocks`/`pendingText` 合并后再排版**（服务端在带引用的块后另起文本块，句号可能落在后一块），思考/工具调用/模板块切断分组。`Format.Link` 会套链接色，不用。 |
| 来源表元数据 | `CitationSource` 除编号/地址/标题外还带站点名（缺省用去掉 `www.` 的域名）、发布日期、摘要、站点图标；先到的引用占位、后到的搜索元数据补全（不覆盖已有值）。`searchResults` 只收搜索结果（不含 deep_search 读过的网页），顺序与编号一致 |
| 来源条与 42 来源卡 | 回复定稿后、正文下、操作行上出现「N 个网页」（流式中不出现）；42 是底部抽屉，逐条显示 序号 / 站点 / 日期 / 标题 / 摘要，条目无选中态，点一条开 43 |
| 思考区的搜索步骤 | 折叠区展开后按块顺序显示「思考 → 搜索 → 思考」：相邻思考块合并成一段，工具调用各占一行纯文字（`搜索：q（N 个网页）` / `打开：标题` / `阅读：标题` / `页内查找：pattern`），标题/耗时仍按全部思考块合计 |
| 原始 HTML | 当字面文本，不进入视图树 |
| 链接与 Markdown 图片 | 链接只放行 http/https、没写协议补 `https://`、解析失败只留文字；`mailto:` **Android 可点**（主动分叉：Web 只显示文字，手机上点了直接写信）；`#页内锚点` 只显示文字；Markdown 图片渲染成指向图片地址的链接文字，不内嵌 |
| CJK 粗体 | `**注意。**后面接着写` 必须闭合（CommonMark 默认闭合不了，需自行处理；`src/` 目前也缺这条） |
| 裸 URL 自动链接 | `https://…` 自动成链接；`www.…` 不会（commonmark 的 autolink 不识别，Web 的 GFM 会）——已知差异 |
| 代码块高亮 | 只高亮 Prism4j 有语法包的语言（31 种 + 别名）；语言名**大小写不敏感**（Web 区分大小写，主动放宽）；未知语言按纯文本 |
| 代码块外壳与 token 配色 | 语言角标显示围栏原文（`infostring`，可能为空），右侧「复制 / 已复制」；背景、圆角、字号照 `src/app/theme.css` 的 `markdown-code-block`，配色按 Web 两张主题表映射（`highlight.css` 的 One Light / Night Owl）；个别嵌套 CSS 规则与 Markdown 专属规则未逐条复刻，未知 token 继承外层或正文色 |
| 数学分隔符/失败 | 与 Web 同一套 micromark 语义（§6）；块级真失败：源码 + 一行轻提示；块级超宽：横向滚动；行内：只显示源码 |
| Mermaid 渲染与识别 | 源码 sanitize 与 dark/default 主题照 Web，渲染器同为 11.10.1，但输出是位图、不可选、不参与文本重排；显式 `mermaid` 围栏优先，无语言围栏/缩进代码首行为 `flowchart`/`graph`（必须带方向）或 Mermaid 关键字时兜底，显式其它语言保持代码块 |
| 任务列表 | 勾选框（`☑`/`□`）接在第一段的行内内容里，与正文同一行；只有第一块不是段落时才单独成段 |
| 流式排版 | 文字每个增量按纯文本追加；按 120/150/200ms（按长度）把前缀全量重解析、每块一个 `RichText` 排版；尾巴紧贴最后一块、不并入模型；流式中不插引用角标，定稿一次插好；超过 20k 字符流式退回纯文本；半截标记在尾巴里保持字面，下一拍自愈，不做稳定前缀方案 |
| 标题行高 | HaliLib 默认标题样式不带 `lineHeight`、会继承正文 24sp；在 `RichTextStyle.headingStyle` 里按级别补齐（h1 36/46、h2 26/34、h3 22/30、h4 20/28、h5 18/26、h6 16/24），否则 36sp 标题换行两行会叠在一起 |

验收方式：**真机对照 + 这张行为表**。共享 golden 语料暂缓——先写测试容易为了迎合测试改实现，等文档稳定、渲染器成型后再补；语料是外部文件，那时补不影响任何已写代码。

## 9. 明确不做

- 正文或整条消息渲染成位图（含「离屏管线当整屏渲染核心」）；直接用 HaliLib 整套渲染器（等于默认 fork）；增量冻结 markdown 解析。
- 自研 LaTeX 排版引擎、行内公式跨行拆分；Android 端引入 KaTeX；内联 Mermaid（v1 仅块级）；渲染 golden 语料（见 §8）；复制任何官方 App 的代码与资源（字体、JS bundle 一律取上游开源来源）。

## 10. 风险与待验证

- **HaliLib 是 alpha**：钉 `1.0.0-alpha03`（alpha04 起改用 Kotlin 2.3 编译，与 Kotlin 2.0.21 不兼容；升级前先评估整条 Kotlin/Compose 工具链，最坏是薄 fork）。实际生效 Compose 1.8.2 / Material3 1.3.2（BOM 声明 1.7.6/1.3.1，被 HaliLib 传递依赖抬升）。
- **JLaTeXMath 的排版质量与行内基线对齐**要在真机对照，不能只看编译通过；行内公式是位图会切断原生文本选择（v1 接受「公式不可选、复制取源码」）。**公式在组合期同步排版**：首次出现的公式（含字体加载）会占住组合线程，一屏多公式时可能一次性卡顿；LruCache 命中后不再付这个成本，若真机明显再挪后台 + 占位。
- **离屏 WebView** 的冷启动、内存与主题切换要实测（`toDataURL` 路径本身风险低）；个别 ROM 可能出空白，已用 `onRenderProcessGone` 与超时降级兜住。
- **两套实现会分叉**：golden 语料延后意味着两端行为差异只能靠人眼发现；改 `src/services/markdown/` 或 `src/components/markdown/` 时要顺手在真机对一次。**代码高亮依赖第三方维护分支**（2023 年后无更新）：语法包比 Web 的 Prism 1.30 旧，颜色与观感差异只能真机对照；换库前先看 §4 决定 6。
- **尾巴追加的 jank 与半截标记闪烁**：尾巴每个增量只重排那一小段；半截标记并入的那一拍若未闭合，下一拍再修；若观感明显，再权衡稳定前缀方案。
