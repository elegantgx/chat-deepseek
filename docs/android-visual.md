# Android 视觉复刻规范（3a-2）

> 唯一事实源是 `docs/android/mockups/screens/` 与 `mockup.css`（`shots/` 是派生截图）。
> 本文把「什么叫复刻」写成可执行的判据、token 与检查表；实现细节以 `ui/theme/`、`ui/components/` 为准。
> 状态：设计底座与聊天组已落地，连接/管理/设置/许可四组已换装并复核过一轮「形状/位置/文案」类失真，
> 仍待真机逐屏验收。

## 1. 判据

复刻的是**结构、层次、信息密度、状态与语气**，不是像素（Compose 与浏览器的字体度量、行高取整、阴影不同，逐像素对齐做不到也不需要）。判据只有一条：

> 把 390dp 宽的截图和对应 `chat-*.png` 并排，是否像同一套设计语言，且每个元素的来源
> 都能指回稿子的某个 class / token。

**假复刻**（review 直接打回）：只改颜色/圆角、尺寸与层次还是 M3 默认；丢稿子里的状态（流式、思考中/展开、停止、失败、上传中/失败、深色）；加稿子没有的按钮或漏掉动作（交互在 3a-1 已冻结，视觉阶段只换皮）；每屏自己发明间距/圆角/字号而不用 `DsDimens`/`DsShapes`/`DsType`；用 Material Icons 代替稿子的手抄图标；只做浅色或深色直接反色。

## 2. 设计系统

| 文件 | 内容 |
| --- | --- |
| `ui/theme/DsTokens.kt` | `DsColors`（明暗原始 token）、`DsType`（按用途的字号/行高）、`DsShapes`（按组件圆角）、`DsDimens`（关键尺寸）、`DsGradients`（40/41 渐变） |
| `ui/AppTheme.kt` | `DeepseekTheme` 下发 token；`MaterialTheme` 只做**未换装屏的过渡兜底**，不映射 token |
| `ui/components/DsComponents.kt` | `DsText`、`DsIcon`、`DsIconButton`、`DsTopBar`、`DsSheet`、`DsSheetHeader`、`DsSourceBar`、`DsChipToggle`、`DsSendButton`、`DsAddButton`、`DsAttachmentTile`、`DsWaitDots`、`DsSmallOutlineButton`、`DsSpinner` |
| `ui/components/DsForms.kt` | 连接/管理/设置三组共用：按钮、`DsField`/`DsPillField`、`DsConfirmDialog`、`DsSettingsGroup`/`DsSettingsRow`、`DsChoiceRow`、`DsPill`、`DsNote`、`DsStepsCard`/`DsPrepRow`、`DsFormMessage`、`DsPlaceholder` |
| `screens/ScreenScaffold.kt` | 三组共用页面壳：56dp 返回栏（34 圆钮 + 居中标题）、`groupBg` 页底、18dp 留白、忙碌/错误行；`PlainScreen` 给 01 用 |
| `screens/SettingsWidgets.kt` | 设置组旧接口的薄包装，实现委托给 DsForms |
| `res/drawable/ds_*.xml` | 从稿子 `<symbol>` 转出的 vector；不再用 `ic_*` Material 图标 |

规则：

1. 换装后的文件里 **grep 不到 `MaterialTheme.`**（只允许出现在 `AppTheme.kt`）。设置卡**不画行间分隔线**；只有弹窗的 `.modal-actions`/`.modal-list` 用 `DsColors.divider`（8%）。
2. 颜色/字号/圆角/关键尺寸只从 token/组件取；屏里出现 `Color(0x…)`、`16.sp`、`22.dp` 这类值前，先确认它是不是该进 token。
3. 缺组件/缺 token 回 root 加，不在屏里自造；同一视觉只能有一个实现。
4. 不引入字体文件：稿子的 `--font-ui` 是系统 sans，Compose `FontFamily.Default` 就是它；等宽用 `FontFamily.Monospace`。
5. 行为（滚动、ripple、文本选区、输入法、返回栈、状态机）不动，视觉只换表现层。

### 2.1 色板

`mockup.css` 的 `:root` 与 `prefers-color-scheme: dark` 一一对应到 `DsColors`：`--bg`、`--text/2/3`、
`--caption`、`--brand(-soft/-line)`、`--border(-soft)`、`--danger`、`--green`、`--fill/2/3`、`--ink-2/3/4`、
`--chip-fill`、`--line`、`--ring`、`--track`、`--tick`、`--dot-mute`、`--green-ink`、`--pending-line`、
`--group-bg`、`--card`、`--bubble`。`--ink-*` 与 `--fill-*` 在深色块里整套替换，不要只换 `--text`。
`--shadow-composer` 深色为 `none`；浅色下按 CSS 的三层参数自绘模糊层（`ChatScreen.composerShadow`），
不用 `Modifier.shadow`（平台 elevation 阴影偏实，真机反馈偏重）。

### 2.2 字号（用途命名）

`DsType.welcome` 22/30 Medium；`pageTitle` 17/24 SemiBold（38/42 抽屉标题、设置页标题）；`topBar` 16/22 Medium；
`body` 16/26（助手正文）；`bubble` 16/24（用户气泡、输入框）；`row`/`rowMedium` 17/22（会话行、设置行）；
`menu` 15.5/22；`button`/`section` 15/20 Medium；`caption` 13/18；`small`/`micro` 12/18、11/15；
`thinking` 14/22；`select` 15/23；`sourceTitle`/`sourceSnippet` 16/23 Medium、13/19；`badge` 11/20 Medium；
`mono`/`monoSmall` 12.5/18、12/18 Monospace。

### 2.3 关键尺寸

- 顶栏 66（不含状态栏）；图标按钮 44；聊天左右 24、条间距 20、底部 10。
- 用户气泡：最大宽度 = 列宽 − 68；内边距 16/10；圆角 22/16/6/22；正文 16/24。
- 思考：条高 34、图标 16、14/22；进行中窗口 110（5 行）、顶边渐隐 10；展开全文段距 10。
- 来源条 30 高胶囊；三个 16 圆标重叠 6、白描边；回复操作 28 圆、图标 16、间距 10。
- 输入卡：24 圆角、1px 描边；输入 16/24；功能行内边距 12；开关 34 高/18 圆角/图标 14；AI 提示（11/16）只在**已有一轮对话**后出现，颜色 `caption`；底部始终预留 24dp，提示出现不顶起输入卡。「+」28（图标 30，外径贴发送圆）、发送/停止 28（图标 14）、两者间距 14；附件瓷砖 76 高。
- 38 菜单：宽 220、行 52、右 16、底 244、圆角 16。
- 39 抽屉 540（约 64%）、42 抽屉 474（约 56%）、顶角 24、头 56、关闭 32 圆。
- 附件：已发送图片 60×54、文件卡 150×54；待发图片 72×64、文件卡 178×64；移除圆 20。
- 12 抽屉宽 310、会话行 50、底部账户行 68。
- 大图查看器固定黑底、关闭是文字按钮（44 高）。

## 3. 屏幕批次

| 批次 | 屏 | 状态 |
| --- | --- | --- |
| 聊天 | 11、37 + 13 张中间态、38、39、40、41、42、43 | 已实现，待真机验收：输入卡浅色投影按 `--shadow-composer` 三层自绘；42 高度按内容走（单条来源只占一条，长了封顶 474 并在抽屉内滚）；39/42 抽屉头 ✕ 32dp、右边距 16dp、与标题同轴 |
| 抽屉 | 12 | 已实现：横向拖动跟手（进度 0–1，松手按速度/阈值吸附）；抽屉 -310dp→0 滑入，聊天页连续 translateX + scale .95 + 固定 24 圆角，位移/缩放/圆角/投影全在 `graphicsLayer` 绘制阶段读进度（每帧只失效绘制、不重组 ChatScreen）；非主窗口区域有蒙版（0.20 起步），页面内容按稿压到 50%；松手吸附用 spring 并带末速度。搜索框点击提示「当前版本暂不支持」，搜索下方按「今天 / 昨天 / N 天前」分组；只有选中行画 ⋯（可点、不显示 ripple 圆影）；长按行变灰、菜单固定在该行下方（重命名 / 删除）；底部账户行是 12/8 圆角卡片、整卡可点进设置、显示真实服务端头像（与 27 共用 `rememberAvatarBitmap`） |
| 连接 | 01–06、08–10、14、16、18、19、44–47 | 已实现并复核（`ConnectScreens.kt`），待真机验收；04/05/08 的初始化步骤卡已画 |
| 管理 | 20–26 | 已实现并复核（`AdminScreens.kt`），待真机验收 |
| 设置 | 13、27–36 | 已实现并复核（`SettingsScreen.kt`/`AccountScreens.kt`/`DataScreens.kt`/`PreferenceScreens.kt`/`LicenseScreen.kt`），待真机验收 |
| 许可 | 无稿 | 按成熟许可页重做：按许可证分组、点开读全文 |

每屏出口仍以 `docs/android-product.md` §8.1 为准；视觉阶段不改跳转。

## 4. 并行约定

- **一个文件只能有一个写者**；共享组件/主题只有 root 能改，子代理只读。
- 每个任务必须附：稿件文件清单、`write_scopes`、必须跑 `testDebugUnitTest assembleDebug`、逐屏自检表（屏号 → 区域 → 用的 token/组件 → 浅/深色 → 状态）。
- 禁止改：`data/`、`Route`/`UiEvent`/`transition`/`effects`、测试断言、i18n key 语义、依赖版本。只改 `ui/screens/**` 与（经 root 同意的）共享组件。
- 子代理不 commit；root 负责集成、跑门禁、最终 diff 复审。截图验收由用户在真机做；子代理至少保证编译、单测与「每个元素能指回稿件」。

## 5. 验收清单

- [ ] `testDebugUnitTest` 与 `assembleDebug` 通过。
- [ ] 浅色/深色各一遍；系统字号大/小各一遍（`fontScale` 不能把布局撑坏）。
- [ ] 390dp 宽无横向溢出；长标题/长文件名省略；输入法弹起不遮输入卡。
- [ ] 稿子里的状态齐全：空态、流式、思考中/展开/收起、来源、停止、失败、附件上传中/失败、录音/取消。
- [ ] 换装文件 `grep -rn "MaterialTheme\\."` 为空；`grep -rn "Color(0x" ui/screens` 只剩白/黑等允许的语义色（优先进 token）。
- [ ] 交互回归：出口表逐条点一遍；视觉改动没有新增/删除动作。
- [ ] 与 `docs/android/mockups/shots/*.png` 并排看结构/层次/密度一致。

## 6. 已知偏差

先记下，不在换皮里偷偷补功能：

- **12 抽屉**：搜索框已按稿画出但功能未接，点击统一提示「当前版本暂不支持」；会话菜单固定在该行下方，最后几行空间不足时 `DropdownMenu` 会翻到上方（系统弹层避让）。会话长按菜单用 `DropdownMenu` 定位在手指位置，38 的消息长按仍是稿子的固定右下浮卡；`DsConfirmDialog` 已统一替代 M3 `AlertDialog`。
- **状态栏/导航栏图标**是系统绘制的，`DeepseekTheme` 只按明暗设置 `isAppearanceLightStatusBars/NavigationBars`；浅色显示深色图标，深色显示浅色图标。
- **动态期缺项**：40/41 波形是静态刻度（真实音量后续接 `AudioRecord` 幅度）；新到文字的流式淡入未做。
- **引用角标**已按稿子 `.cite` 做成浅灰圆角徽标（15dp 高、4 圆角、fill3 底、10sp 等宽数字、抬到基线上方 5dp），用 `InlineContent` 画（SpanStyle 的底只能是矩形），整块可点。
- **02**：没有历史远程地址时不画稿子示例里的 `https://chat.example.com`；本机卡副文案改为「127.0.0.1 · 调用模型需联网」（稿子写「无需网络」，与事实不符）。**01** 冷启动不显示「正在启动…」（那一屏只有鲸鱼和按钮）。
- **04/05/08 步骤卡**：ipc 只报「初始化成功/失败」不报阶段；04 的第一步「创建数据目录」依据 DI 的 `mkdirs()` 已建好，05 按稿把失败画在第一步（实际失败也可能在第二步，等 ipc 报阶段后再改）。**09/10「本机维护」**副标题（账户数/备份数）依赖管理面登录态，拿不到时行退化为单行，不编数字。
- **18/19/20/26**：18 的「版本」行缺数据（探活只取成功与否，不扩数据层），只留「地址 / 账户」；19/45 的账户行用断开前最后一份身份补，冷启动直接落 45 且本进程从没连过时该行不出现；20 的账户行稿子里有 chevron 但出口表没有详情页（行不可点），不画箭头；26 的备份目录是可编辑字段、保留绝对路径，只读格（监听/数据目录）显示相对 App 私有目录的 `files/...` 写法。
- **31** 只留稿子的「胶囊输入 + 确认」，有没有 Key 由 30 的 API Key 行说明；**许可页**按许可证分组、每行组件名 + 版本、点开整页读 `assets/licenses/` 原文，页首没有导语，GPL 组后保留一句人话解释。
- **确认弹窗**（24/25/47）盖在底页上：47 把 13 画在下面，24/25 底页复用 23（同一份代码，数据没读回来前不弹窗）；标题/正文块级居中（`fillMaxWidth()` + `text-align: center`），返回栏标题两侧各留 34+8dp 槽位不压返回键。**忙碌态不占一行、不转圈**，只把状态卡指示灯改品牌色（04 步骤卡内部的转圈保留）。**弹窗遮罩只有稿子那一层 32%**：`DsModalDialog` 用窗口主题 `DsDialogTheme`（`backgroundDimAmount = 0`）在窗口创建时关掉平台暗度；35/36 的遮罩点击/返回取消是系统行为，稿子没画「取消」行。
- **文案与标签**：状态卡第一行标签叫「监听」不叫「监听地址」（26 的表单字段仍是「监听地址」）；11 空态顶栏不显示标题（「新对话」只作 37 里标题为空时的兜底）；37 思考折叠箭头三态照稿（收起右箭头 / 思考中展开竖向双箭头 / 全文向下单箭头），已停止回复顺序为 已停止生成 → 继续生成 → 复制/朗读/重新生成 → 分支行。
- **动态期补充**：04 初始化步骤卡按连续进度播放（`InitPacing.STEP_MS` 每步 2s，04 最短停留 4.5s，由 `ConnectionController` 兜住，真实更慢时以真实为准），进行中圆标转圈 900ms、到整数交叉淡成对钩、步骤间灰线平滑变绿；04 只推进前两步，第三步交棒给 06/08，初始化进行中不响应返回（否则会从 06 退到未初始化的 03）。08 落屏后停 `InitPacing.READY_DISPLAY_MS`（2.5s），第三步先露 300ms 转圈再淡成对钩（600ms），之后自动进 09。14 的「正在检查连接」画在地址框上（16dp 转圈在框内右侧 `DsField.trailing`，框用 1.5px 品牌色描边）。
- **图标**按 `screens/*.html` 的 `<symbol>` 原路径重画：设置/连接组用 24 描边版（`ds_globe_line`、`ds_chevron_line`、`ds_doc` 24 版、`ds_user` 24 版，`ds_sliders` 横线在圆钮处断开、圆钮描边），聊天组保留各自稿子的变体（`ds_globe`、`ds_chevron_right`、`ds_file` 16 版）。
