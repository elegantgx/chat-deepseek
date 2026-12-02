# Android 聊天渲染

> 本文钉死 Android 端「内容怎么画」。产品形态与通道分工见 `docs/android-product.md`，
> 本地控制面见 `docs/ipc.md`。
> 当前状态：**第 2–5 步（Markdown 排版、代码高亮、数学、Mermaid）都已真机走通；第 6 步（流式呈现）已接
> 连续纯文本 + 节流前缀格式化 + 轻量档；真机修掉过两次：拍点重排闪烁（去掉 `BoxWithConstraints`）
> 和前面的块整段丢失（按块渲染），2026-12-01 真机确认内容完整、视口不跳；
> 节拍收到 120ms 并按长度放宽；把尾巴并回最后一块会重新引入拍点闪烁，已改回「独立尾巴紧贴」。
> 第 7 步（来源与工具步骤）已接：来源表带站点/日期/摘要，来源条 → 42 来源卡 → 43 站内浏览；
> 思考折叠区按块顺序显示搜索/打开步骤；角标可点留 3a-2。**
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
**流式期间文字连续按纯文本追加，按 120/150/200ms 的节拍只把前缀全量重解析、按轻量档排版；定稿后完整排版一次**。
任何情况下都不把整条消息渲染成位图。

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
7. **流式：连续纯文本 + 定帧格式化 + 定稿增强。** 见 §5。

## 5. 流式呈现

两个状态，没有第三种：

```text
streaming  文字每个增量都按纯文本追加 → 紧随最后一个块（不解析 markdown）
   │       按 streamRenderIntervalMs 的节拍（120ms 起，6k/12k 字放宽到 150/200ms）
   │       把「上一拍之前的前缀」全量重解析、每块一个 RichText → 轻量档排版
   │       前缀之后新到的文字仍是纯文本；下一拍并入前缀，再排版
   │       停止/出错/正常结束时立即切最新（不等下一拍）
   ▼
settled    最终全文解析一次 → 完整渲染（高亮、公式位图、Mermaid 出图、引用角标）
```

要点（2026-12-01 定）：

1. **文字连续、格式化定帧。** 定帧输出不是流式；所以文字每个增量都追加，只有「把前缀
   解析成 Markdown 并排版」这件事按节拍做。节拍从 250ms 收到 120ms（快流更跟手），
   6k/12k 字以上放宽到 150/200ms，避免单拍重排超过一帧；`streamRenderIntervalMs` 有单测。
2. **尾巴紧贴最后一块，但不并进模型。** 尾巴单独成段会多出 8dp 断缝（真机「另起一行
   再吸上去」）；并进最后一块又会让列表/表格在每个增量上整块重排，真机表现为拍点闪烁
   （2026-12-01 回归后确认）。现在尾巴是独立纯文本、紧接最后一块且不加段距，拍点并入
   前缀后消失。`render/PlainTail.kt`（合并版）已删除。
3. **流式只降级重节点。** 代码块不高亮、公式显示源码、Mermaid 按代码块；定稿再换完整实现。
   半截公式/半截图每个中间态都是新缓存键，重做既浪费又污染缓存。
4. **流式正文按块渲染、不套整段 `RichText`（2026-12-01 真机反馈修复）。** 真机录屏：
   正文有 2215 字，屏幕只画出最后约 300 字——整段塞进一个 `RichText` 时前面的块丢了。
   现在拍点把前缀解析成 `MdBlock`，**每块一个 `MarkdownBlock`（各自一个 `RichText`）**，
   尾巴是最后一块下面的独立纯文本（紧贴、不并入）；`MdBlock`/`MdInline` 标了 `@Immutable`，
   内容相等的块参数相同、Compose 直接跳过，变了的块只重排自己。定稿仍走整段
   `MarkdownText`（带引用角标）。
5. **流式正文不套 `BoxWithConstraints`（2026-12-01 真机反馈修复）。** 它是子组合布局，
   内容在测量阶段才组合，状态更新会晚一帧（同一帧里主组合、绘制、子组合的顺序不保证），
   拍点会先画出上一拍的 layout。真机表现是「新格式化的那句先从第一句重排、闪一下才落到
   末尾」。正文列宽改由 `AssistantBody` 用 `onSizeChanged` 量一次、作为 `MarkdownText` 的
   `maxWidthPx` 传下去；公式位图只在定稿档渲染，宽度也只在那时用得上。`MathBlockView` /
   `MermaidBlockView` 里的 `BoxWithConstraints` 只在定稿档出现，内容是静态的，不在此列。

为什么格式化要节流：**纯解析成本很低**（commonmark 0.24 实测 1KB 0.6ms、10KB 2ms、50KB 5ms，
桌面 JVM；Android 慢几倍但仍是毫秒级），真正贵的是 Compose 整篇重排与
Prism4j/JLaTeXMath/WebView。尾巴只是纯文本追加，不触发重解析；前缀本身按节拍才重新
解析/排版一次（见 §10 风险 11）。

节流按**时间**而不是帧数：60Hz / 120Hz 设备上「每 N 帧」频率差一倍，掉帧还会漂移。
当前用 `streamRenderIntervalMs`：120ms 起，6k/12k 字以上放宽到 150/200ms（按长度分档，
不做逐次耗时测量）。Web 端 `useThrottleMarkdownRender` 用的是「上次渲染耗时 ×2、上限 2s」；
Android 先按长度自适应，真机量到压力再改成按耗时。
正文超过 20k 字符时流式退回纯文本（`STREAMING_MARKDOWN_MAX_CHARS`），避免单次重排过大；
定稿仍然完整排版。

**流式中不插入引用角标**：尾巴是纯文本，角标插在前缀末尾会随着新文字来回跳；定稿一次插好。

**仍然不做增量冻结解析器。** 每一拍都是「当前前缀 → 一次解析」，尾巴只是纯文本追加，
不维护增量 parser 状态。定稿再完整渲染一次（前缀通常与最后一拍相同，解析会命中缓存）。

半截标记（`*标题`、未闭合围栏、`$x^2`）在尾巴里保持字面；并入前缀的那一拍若仍未闭合，
下一拍再修。这是解析式流式的固有代价。**不做**「只在完整块边界格式化」的稳定前缀方案：
长段落会一直等到段落结束才排版，违背「流式中就能读」的初衷。

与 `src/` 的差异（已知、可接受）：两端都做节流格式化，Android 额外把尾巴保持纯文本、
并降级代码高亮/公式/Mermaid；两者最终定稿结果必须一致，中间过程允许不同。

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

### 5.2 气泡的其它状态（2026-12-01 补稿；3a-2 的视觉规范）

六张中间态稿在 `docs/android/mockups/screens/`：`chat-main-thinking`（思考中：限行窗口）、
`chat-main-thinking-open`（点开后的全文）、`chat-main-streaming`（正文在增长）、
`chat-main-files`（附件）、`chat-main-stopped`（已停止）、`chat-main-reply-failed`（失败）。
它们**不是新路由**，是 37 在同一条数据上的样子；判据以本节为准。

**本节是 3a-2 的视觉规范**：3a-1 只用原生 Material3 保留可交互的行为；2026-12-02
已经把思考 5 行窗口、更小更浅的思考字与自动跟到最新做进 3a-1，但顶边渐隐、竖向双箭头、
配色/字体/间距、手抄图标、气泡形状、输入卡外形、附件缩略图、等待动画仍从 3a-2 起按本节做。

- **思考折叠**：
  - 思考进行中（还没有正文）：折叠条展开，思考正文放进**固定 5 行高（110dp）的窗口**里，
    随新内容自动跟到最新，用户上滑后不抢；窗口内段间距归零，窗口高度是行的整数倍，
    顶边才不会切在半截字上，再加一道 10dp 的顶边渐隐提示「上面还有」。标题行右侧是
    **竖向双箭头**（可展开），点它或点窗口切到全文。
  - **正文开始到达时自动收起**为「已思考（用时 N 秒）」，之后不再自动展开；此后再点开
    **只显示全文**，不再回到限行窗口（全文与 `chat-main-thinking-open` 同一结构，
    标题换成「已思考（用时 N 秒）」）。用户手动点过折叠后以用户的为准
    （状态按消息 id 记在界面层，不进会话 JSON）。
  - 用时 = 各 `thinking` 块的 `elapsedSeconds` 之和，缺它就用 `startedAt`/`endedAt`（思考中用 now），
    至少 1 秒——照 Web 的 `getTotalThinkingSeconds`。没有正文就停止的回复，标题用
    「已停止思考」（Web 的 `messageThinkStopped`）。
- **等待首字**：无思考、无正文、流式中——三个点（照 Web），不另写「正在回复…」。
- **分支 `n / m`**：只在同一父节点有多条兄弟时出现（照 Web 的 `BranchSwitcher`，`ids.length <= 1`
  直接不画）；单版本时底部只留复制/朗读/重新生成那一行。
- **回复收尾**：失败只给一行红色提示（14/22、警告图标、`error.message` 原文），底部操作行照常，
  重新生成不单独提亮；停止是弱化的「已停止生成」+ outlined「继续生成」
  （`continueReply` 只对可续写的回复出现）。
  401 与 Key 失效仍走统一语义（401 推登录页），不在气泡里造第二套错误分类。
- **附件**：用户消息的图片是 132×99 圆角缩略（走 `GET /api/v1/files/<id>` 下载，失败降级成文件行），
  其它文件是一行卡（图标 + 文件名 + 大小），与气泡同列右对齐、间距 8dp；文件名不进气泡正文。
  输入卡的待发附件 166×52（缩略 40、两列、超出横向滚动），上传中转圈 +「上传中…」，
  失败红边 +「上传失败 · 重试」，右上角移除；附件没传完发送键禁用（与 `prepare()` 同一判据）。
- **短会话贴顶**：只有一条问答时内容贴顶（稿子里的 `.chat-stream.is-top`），长内容才贴底——
  实现里 `LazyColumn` 天然贴顶，不要为了让稿子「填满」加底部分隔。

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
- 这个 WebView **必须断网**：`shouldInterceptRequest` 除自家 assets 与页面内联的
  `data:`/`blob:`（SVG 光栅化用）外一律返回空响，只开 JS。Mermaid 源码来自模型，属于不可信输入。
- `securityLevel: 'strict'`、`suppressErrorRendering: true`；对 `<img>/<image>` 标签做转义，
  与 `src/services/markdown/mermaid.ts` 的 `sanitizeMermaid` 行为一致。
- **强制 `<text>` 标签（`htmlLabels: false` + `flowchart.htmlLabels: false`）**：strict 模式
  默认仍用 `<foreignObject>` 装 HTML 标签；Android WebView 把 SVG 塞进 `<img>` 再光栅化时，
  foreignObject 里的 HTML 可能画不出来（整张图空白/失败）。关掉后标签是 `<text>/<tspan>`，
  CJK 走系统字体；改这一项必须同步 `MermaidInfo.RENDERER_VERSION`，让旧 PNG 缓存失效
  （2026-12-01，v2）。
- 缓存键：`hash(源码, 主题, 显示宽度, 密度, 渲染器版本)`；磁盘 PNG + 内存有界缓存。
- **尺寸预留**：先占位再填图，否则图下来时整段文字会跳。
- **识别**：显式 `mermaid` 围栏优先；无语言围栏/缩进代码的首行是 `flowchart`/`graph`
  （必须带方向）或 Mermaid 专属关键字时兜底识别；显式其它语言不抢。普通代码块不会因为
  出现 `graph = ...` 之类被误判（2026-12-01 加，覆盖嵌套/无语言围栏）。
- 失败：显示原代码块 + 「图表渲染失败」+「重试」；源码本来就在代码块里，不需要点开看。
  失败信息（failure/message/源码长度/宽度）写 logcat 的 `MermaidRenderer` tag。
- **2026-12-01 后续修正（2026-12-02 真机验收通过）**：强制 `htmlLabels:false` 使 SVG 用 `<text>` 标签、
  无语言围栏/缩进代码按首行关键字兜底识别、失败卡片重试与 `MermaidRenderer` 日志；
  `RENDERER_VERSION` 已升到 `png-2`，旧 PNG 缓存失效。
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
| `[citation:N]` | 解析为角标；来源不存在则整段删除。编号与 Web 的 `SourceRegistry` 一致（同 URL 只占一号、按搜索结果出现顺序）。**2026-12-02 起可点（A′）**：HaliLib 的文本是 Compose `BasicText`（不是画布），角标用 `InlineContent` 画成稿子 `.cite` 的浅灰圆角徽标（15dp 高、4 圆角、10sp 等宽数字、抬到基线上方 5dp，整块可点；SpanStyle 的 background 只能是矩形，做不出圆角），点击打开 42 且**只显示被点的那一条来源**（编号即来源表 index，`Route.SourceCard.sourceIndex`）；「N 个网页」入口才是完整 `sources` 总览（含 deep_search 读过的网页），条目不设选中态、不自动滚动/高亮。`Format.Link` 会套链接色，不用。**2026-12-02 文本块合并**：服务端在带引用的块后另起文本块，句号可能落在后一块；Android 以前逐块渲染，句号就成了独立段落。现在照 Web 的 `joinTextBlocks`/`pendingText` 把相邻文本块先合并成 `RenderedTextGroup` 再排版，思考/工具调用/模板块切断分组。 |
| 来源表元数据 | `CitationSource` 除编号/地址/标题外还带站点名（缺省用去掉 `www.` 的域名）、发布日期、摘要、站点图标；先到的引用占位、后到的搜索元数据补全（不覆盖已有值）。`searchResults` 只收搜索结果（不含 deep_search 读过的网页），扫码顺序与编号一致 |
| 来源条与 42 来源卡 | 回复定稿后、正文下、操作行上出现「N 个网页」（流式中不出现：来源还在长，数字每拍都变）；42 是底部抽屉，逐条显示 序号 / 站点 / 日期 / 标题 / 摘要，条目不设选中态，点一条开 43。视觉（3 个圆标、角标、抽屉外形）留 3a-2 |
| 思考区的搜索步骤 | 折叠区展开后按块顺序显示「思考 → 搜索 → 思考」：相邻思考块合并成一段，工具调用各占一行纯文字（`搜索：q（N 个网页）` / `打开：标题` / `阅读：标题` / `页内查找：pattern`），标题/耗时仍按全部思考块合计。图标、连线、限行窗口留 3a-2（这些中间态还没有稿） |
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
| Mermaid 识别 | 显式 `mermaid` 围栏优先；无语言围栏/缩进代码的首行是 `flowchart`/`graph`（**必须带方向**）或 Mermaid 专属关键字时兜底识别；显式语言不是 `mermaid` 的保持代码块，普通代码不误判 |
| 任务列表 | 勾选框（`☑`/`□`）接在第一段的行内内容里，与正文同一行；只有第一块不是段落时才单独成段，不能把勾选框当独立块（2026-12-01 真机反馈） |
| 流式排版 | 文字每个增量按纯文本追加；按 120/150/200ms（按长度）把前缀全量重解析、每块一个 `RichText` 排版（段落/标题/列表/引用/表格正常排，代码块不高亮、公式显示源码、Mermaid 按代码块）；尾巴是紧贴最后一块的独立纯文本、不并入模型；流式中不插引用角标，定稿一次插好。正文超过 20k 字符时流式退回纯文本 |
| 流式半截标记 | 尾巴是纯文本，`*标题` 在并入前缀前保持字面；并入的那一拍若仍未闭合，下一拍自愈；不做稳定前缀方案 |
| 标题行高 | HaliLib 默认标题样式不带 `lineHeight`，会继承正文 24sp；在 `RichTextStyle.headingStyle` 里按级别补齐（h1 36/46、h2 26/34、h3 22/30、h4 20/28、h5 18/26、h6 16/24）。否则 36sp 标题一换行两行就会叠在一起（2026-12-01 真机截图定位） |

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
   2026-12-02 解析 debugRuntimeClasspath：实际生效的是 Compose UI/Foundation/Runtime **1.8.2**、
   Material3 **1.3.2**（BOM 2024.12.01 声明 1.7.6/1.3.1，HaliLib alpha03 的传递依赖把 Compose
   提到 1.8.2）；2026-12-01 真机验证 alpha03 在这套组合上的排版/表格/链接正常，本轮 JVM 单测与
   `assembleDebug` 也通过。
2. **JLaTeXMath 的排版质量与行内基线对齐**要在真机上对照，不能只看编译通过。
3. **离屏 WebView** 的冷启动、内存与主题切换要实测（`toDataURL` 路径本身风险低）。
   Mermaid 失败的诊断信息（failure/message/源码长度/宽度）写在 logcat 的 `MermaidRenderer` tag；
   失败卡片带「重试」，重试会清掉该图的失败记忆并重新排队。引擎只对 `WebViewUnavailable`
   锁死整条管线，页面加载超时/单张图失败不再毒化后续图（2026-12-01 修）。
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
11. **尾巴追加的 jank 风险**：尾巴是独立纯文本，每个增量只重排那一小段；如果把它并进
   最后一块，列表/表格会在每个增量上整块重排（真机表现为拍点闪烁，2026-12-01 回退）。
   前缀本身按 120/150/200ms 才重排一次，重节点也已降级；20k 字符上限是兜底。真机需要
   看长段落、长代码的跟手程度；不够就把尾巴更新降到帧率以下，或把解析挪到后台。
12. **半截标记闪烁**：尾巴是纯文本，`*标题` 在并入前缀前不会变粗；并入的那一拍若仍未闭合，
   下一拍再修。若真机观感明显，再考虑「只在完整块边界格式化」的稳定前缀方案，但长段落
   会一直等到段落结束才排版，需要权衡。

## 11. 实现顺序（只定形状，不排期）

1. 消息区骨架：块列表 + 定稿渲染入口（先用纯文本，跑通数据流）
   —— **2026-12-01 已落地并真机走通**（`ui/screens/chat/`：真消息列表、按会话草稿、
   发送/停止、发送后揭示/回到底部、保存失败横幅）。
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
   41 条管线单测 + 3 条识别单测；真机验过 flowchart/sequence、深浅色、失败降级与缓存命中）
6. 流式呈现（发送后揭示、淡入、保底高度、防抖）
   —— **2026-12-01 已接「连续纯文本尾巴 + 节流前缀格式化 + 轻量档」；真机确认内容完整、
   视口不跳；已按块渲染、尾巴独立紧贴、节拍收到 120ms 并按长度放宽**。
   **2026-12-02 滚动改为发送后揭示**：`SendReveal` 以固定速度（一屏约 2.5 秒）一直滚，
   直到最后一条用户气泡完全移出视口上沿；不按时间结束，也不追内容。气泡本来就不在视口里
   时先瞬移到底部，再判断是否继续滚；用户一触摸立即停，本轮不再恢复，下一轮发送/继续重置。
   右下角（输入框右上方）有下箭头「回到底部」，只在不在底部且不在揭示时出现，点击只跳一次、
   不恢复跟随。`FollowPolicy` 只保留「换消息时是否贴底 / 用户是否接管」；6 条揭示测试 +
   21 条跟随/距底测试。思考区在思考中用更小更浅的字、限高 5 行并窗口内自动跟到最新；
   思考结束默认收起，手动展开看全文。仅「新到文字淡入」未做（保底高度与防抖已可用），等视觉阶段按真机手感调。
7. 来源与工具步骤（42/43 的渲染侧）
   —— **2026-12-01 已落地（2026-12-02 真机验收通过）**：来源表扩元数据（站点/日期/摘要/图标）与
   `searchResults`；思考折叠区按块顺序显示搜索/打开/阅读步骤（`replySteps`）；
   「N 个网页」来源条 → 42 底部抽屉 → 43 站内浏览（WebView）。
   **2026-12-02**：角标可点（A′）已补；点角标只显示该条来源，42 总览仍用完整 `sources`、
   来源条计数同步；圆标缩略图、抽屉/步骤的视觉留 3a-2。

> 已知缺口（2026-12-01 真机发现，2026-12-02 补）：边想边搜时服务端会下发「思考 → 搜索 → 思考」的块序列。
> 现在折叠区展开能看到中间的工具步骤行（思考合并 + 搜索步骤），不再像断开的思考；
> **正文角标已可点**（A′，点击打开 42 只显示该条来源；42 不新增高亮/自动滚动），
> 图标/连线/限行等视觉随视觉阶段；角标 10sp 命中区与 38 长按手势竞争已真机验过、按可用处理。
