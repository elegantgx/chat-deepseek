# Android 视觉复刻规范（3a-2）

> 状态：2026-12-02 起执行。A 底座、聊天组（11/37 + 38/39/40/41/42/43 + 12 抽屉）已落地；
> 连接/管理/设置/许可四组已于 2026-12-02 换装，**2026-12-05 按稿逐屏复核并修正了一轮
> 「形状/位置/文案」类失真**（02 的首次态、错误行位置、设置页脚、分隔线、步骤卡等）。
> 四组仍待真机验收。
>
> 唯一事实源是 `docs/android/mockups/screens/` 与 `mockup.css`（`shots/` 是派生截图）。
> 本文把「什么叫复刻」写成可执行的判据与检查表；实现细节以 `ui/theme/`、`ui/components/` 为准。

## 1. 判据

复刻的是**结构、层次、信息密度、状态与语气**，不是像素。Compose 与浏览器的字体度量、
行高取整、阴影不同，逐像素对齐既做不到也不需要。判据只有一条：

> 把 390dp 宽的截图和对应 `chat-*.png` 并排，是否像同一套设计语言，且每个元素的来源
> 都能指回稿子的某个 class / token。

**假复刻**（review 直接打回）：

- 只改颜色/圆角，尺寸、层次、间距还是 M3 默认；
- 丢稿子里的状态（流式、思考中/展开、停止、失败、上传中/失败、深色）；
- 加稿子没有的按钮，或漏掉稿子里的动作（交互已经在 3a-1 冻结，视觉阶段只换皮）；
- 每个屏自己发明间距/圆角/字号，而不是用 `DsDimens` / `DsShapes` / `DsType`；
- 用 Material Icons 代替稿子的手抄图标；
- 只做浅色，或深色直接反色/加滤镜。

## 2. 设计系统

| 文件 | 内容 |
| --- | --- |
| `ui/theme/DsTokens.kt` | `DsColors`（明暗原始 token）、`DsType`（按用途的字号/行高）、`DsShapes`（按组件的圆角）、`DsDimens`（关键尺寸）、`DsGradients`（40/41 渐变） |
| `ui/AppTheme.kt` | `DeepseekTheme` 下发 token；`MaterialTheme` 只做**未换装屏的过渡兜底**，不映射 token |
| `ui/components/DsComponents.kt` | `DsText`、`DsIcon`、`DsIconButton`、`DsTopBar`、`DsSheet`、`DsSheetHeader`、`DsSourceBar`、`DsChipToggle`、`DsSendButton`、`DsAddButton`、`DsAttachmentTile`、`DsWaitDots`、`DsSmallOutlineButton`、`DsSpinner` |
| `ui/components/DsForms.kt` | 连接/管理/设置三组共用：`DsPrimaryButton`/`DsSecondaryButton`/`DsGhostButton`/`DsDangerButton`、`DsField`/`DsPillField`、`DsConfirmDialog`、`DsSettingsGroup`/`DsSettingsRow`、`DsChoiceRow`、`DsPill`、`DsNote`、`DsStepsCard`/`DsPrepRow`、`DsFormMessage`、`DsPlaceholder` |
| `screens/ScreenScaffold.kt` | 三组共用页面壳（已换装）：56dp 返回栏（34 圆钮 + 居中标题）、`groupBg` 页底、18dp 留白、忙碌/错误行；`PlainScreen` 给 01 用。root 所有，子代理只读 |
| `screens/SettingsWidgets.kt` | 设置组旧接口的薄包装（`SettingsGroup`/`SettingsRow`/`FormField`/`ConfirmDialog`…），实现已委托给 DsForms；root 所有 |
| `res/drawable/ds_*.xml` | 从稿子 `<symbol>` 转出的 vector；不再用 `ic_*` Material 图标 |

规则：

1. 换装后的文件里 **grep 不到 `MaterialTheme.`**（`MaterialTheme` 只允许出现在 `AppTheme.kt`）。
   设置卡**不画行间分隔线**（稿子没有）；只有弹窗的 `.modal-actions`/`.modal-list` 用
   `DsColors.divider`（8%）。
2. 颜色/字号/圆角/关键尺寸只从 token/组件取；屏里出现 `Color(0x…)`、`16.sp`、`22.dp`
   这类值前，先确认它是不是该进 token。
3. 缺组件/缺 token 回 root 加，不在屏里自造；同一视觉只能有一个实现。
4. 不引入字体文件。稿子的 `--font-ui` 是系统 sans（Roboto/Noto），Compose `FontFamily.Default`
   就是它；等宽用 `FontFamily.Monospace`。
5. 行为（滚动、ripple、文本选区、输入法、返回栈、状态机）不动；视觉只换表现层。

### 2.1 色板对照

`mockup.css` 的 `:root` 与 `prefers-color-scheme: dark` 一一对应到 `DsColors`：

`--bg`、`--text`、`--text-2`、`--text-3`、`--caption`、`--brand`、`--brand-soft`、`--brand-line`、
`--border`、`--border-soft`、`--danger`、`--green`、`--fill`、`--ink-2`、`--ink-3`、`--ink-4`、
`--fill-2`、`--fill-3`、`--chip-fill`、`--line`、`--ring`、`--track`、`--tick`、`--dot-mute`、
`--green-ink`、`--pending-line`、`--group-bg`、`--card`、`--bubble`。

`--ink-*` 与 `--fill-*` 在深色块里整套替换，不要只换 `--text`。
`--shadow-composer` 深色为 `none`；浅色下按 CSS 的三层参数自绘模糊层（`ChatScreen.composerShadow`），
平台 elevation 阴影偏「实」，真机反馈偏重后不再用 `Modifier.shadow`。

### 2.2 字号（用途命名）

| token | 字号/行高 | 用在哪 |
| --- | --- | --- |
| `DsType.welcome` | 22/30 Medium，-0.22sp | 11 欢迎语 |
| `DsType.pageTitle` | 17/24 SemiBold | 38/42 抽屉标题、设置页标题 |
| `DsType.topBar` | 16/22 Medium | 聊天顶栏、43 网页标题 |
| `DsType.body` | 16/26 | 助手正文 |
| `DsType.bubble` | 16/24 | 用户气泡、输入框 |
| `DsType.row` / `rowMedium` | 17/22 | 会话行、设置行 |
| `DsType.menu` | 15.5/22 | 38 菜单项 |
| `DsType.button` | 15/20 Medium | 按钮、来源瓷砖 |
| `DsType.section` | 15/20 Medium | 分节标题 |
| `DsType.caption` | 13/18 | 说明、按钮小字 |
| `DsType.small` / `micro` | 12/18、11/15 | 次级信息、角标 |
| `DsType.thinking` | 14/22 | 思考条/思考正文/收尾提示 |
| `DsType.select` | 15/23 | 39 纯文本 |
| `DsType.sourceTitle` / `sourceSnippet` | 16/23 Medium、13/19 | 42 来源 |
| `DsType.badge` | 11/20 Medium | 42 序号 |
| `DsType.mono` / `monoSmall` | 12.5/18、12/18 Monospace | 地址、key |

### 2.3 关键尺寸

- 顶栏 66（不含状态栏）；图标按钮 44；聊天左右 24、条间距 20、底部 10。
- 用户气泡：最大宽度 = 列宽 − 68；内边距 16/10；圆角 22/16/6/22；正文 16/24。
- 思考：条高 34、图标 16、14/22；进行中窗口 110（5 行）、顶边渐隐 10；展开全文段距 10。
- 来源条 30 高、胶囊；三个 16 圆标重叠 6、白描边；回复操作 28 圆、图标 16、间距 10。
- 输入卡：24 圆角、1px 描边；输入 16/24；功能行内边距 12；开关 34 高/18 圆角/图标 14；
  AI 提示（11/16）只在**已经有一轮对话**后出现，颜色 `caption`，比输入框弱一档；
  底部始终预留 24dp 高度，提示出现时不会把输入卡往上顶。
  「+」28（图标 30，外径贴发送圆）、发送/停止 28（图标 14）、两者间距 14；附件瓷砖 76 高。
- 38 菜单：宽 220、行 52、右 16、底 244、圆角 16。
- 39 抽屉 540（约 64%）、42 抽屉 474（约 56%）、顶角 24、头 56、关闭 32 圆。
- 附件：已发送图片 60×54、文件卡 150×54；待发图片 72×64、文件卡 178×64；移除圆 20。
- 12 抽屉宽 310、会话行 50、底部账户行 68。
- 大图查看器固定黑底、关闭是文字按钮（44 高）。

## 3. 屏幕批次

| 批次 | 屏 | 状态 |
| --- | --- | --- |
| 聊天 | 11、37 + 13 张中间态、38、39、40、41、42、43 | 已实现，待真机验收：输入卡浅色投影按 `--shadow-composer` 三层自绘（不透明度 1–3%，深色 none）；42 高度按内容走（单条来源就只占一条，长了封顶 474 并在抽屉内滚）；39/42 抽屉头 ✕ 32dp、右边距 16dp、与标题同轴；思考标题不加按压灰层 |
| 抽屉 | 12 | 已实现：横向拖动**跟手**（进度 0–1，松手按速度/阈值吸附），**抽屉自身 -310dp→0 滑入**，聊天页连续 translateX + scale .95（绕屏幕中心，可见左缘 321.75dp）+ **固定 24 圆角**；页面层是**整屏 fillMaxSize**，位移/缩放/圆角/投影全在 `graphicsLayer` 的绘制阶段读进度（动画每帧只失效绘制、不重组 ChatScreen）；**非主窗口区域有一层蒙版**（抽屉上、页面卡片下，0.20 起步），蒙版与卡片投影都随拉开变浅（投影拖动中约 20dp → 全开仍保留 10dp 环影）、页面内容按稿子压到 50%；松手吸附用 spring 并带拖动末速度（猛拉一下顺着方向走完，不再先停住再走）；搜索框点击提示「当前版本暂不支持」；搜索下方按「今天 / 昨天 / N 天前」分组；**只有选中行**画 ⋯（可点开菜单、不显示 ripple 圆影），长按或点整行都作用在该行，长按行变灰、菜单固定在该行下方（重命名铅笔 / 删除红垃圾桶）；底部账户行是左右 12、底 8 的圆角卡片，按下反馈也被裁成圆角卡片（不再是横穿抽屉的灰条），整卡可点进设置；账户行显示**真实服务端头像**（`ConnectionInfo.avatar` 解码后画进 36dp 圆，与 27 共用 `rememberAvatarBitmap`），没头像才回退稿子的人像图标 |
| 连接 | 01–06、08–10、14、16、18、19、44–47 | 已实现并复核（`ConnectScreens.kt`），待真机验收；04/05/08 的初始化步骤卡已画（05 的失败步骤见 §7） |
| 管理 | 20–26 | 已实现并复核（`AdminScreens.kt`），待真机验收 |
| 设置 | 13、27–36 | 已实现并复核（`SettingsScreen.kt` / `AccountScreens.kt` / `DataScreens.kt` / `PreferenceScreens.kt` / `LicenseScreen.kt`），待真机验收；13 的页脚随内容滚动、设置卡不画分隔线 |
| 许可 | 无稿 | 2026-12-05 按成熟许可页重做：按许可证分组、点开读全文（见 §7） |

每个屏的出口仍以 `docs/android-product.md` §8.1 为准；视觉阶段不改跳转。

## 4. 并行约定

- **一个文件只能有一个写者**；共享组件/主题只有 root 能改，子代理只读。
- 每个任务必须附：稿件文件清单、`write_scopes`、必须跑 `testDebugUnitTest assembleDebug`、
  逐屏自检表（屏号 → 区域 → 用的 token/组件 → 浅/深色 → 状态）。
- 禁止改：`data/`、`Route`/`UiEvent`/`transition`/`effects`、测试断言、i18n key 语义、
  依赖版本。只改 `ui/screens/**` 与（经 root 同意的）共享组件。
- 子代理不 commit；root 负责集成、跑门禁、最终 diff 复审。
- 截图验收由用户在真机做；子代理至少保证编译、单测与「每个元素能指回稿件」。

### 4.1 2026-12-02 并行换装的写权

| 组 | 子代理独占写权 | 稿件 |
| --- | --- | --- |
| 连接 | `ui/screens/ConnectScreens.kt` | `launch`、`server-picker`、`server-uninit`、`server-preparing`、`server-failed`、`account-create(-error)`、`server-ready`、`server-stopped`、`server-local`、`server-healthz(-ok/-failed)`、`server-remote-login(-error)`、`server-remote-detail(-offline/-failed)`、`server-local-login`、`logout-confirm` |
| 管理 | `ui/screens/AdminScreens.kt` | `server-accounts`、`server-accounts-add`、`server-backups`、`server-backup-detail`、`server-backup-restore-confirm`、`server-backup-delete-confirm`、`server-host` |
| 设置 | `ui/screens/SettingsScreen.kt`、`AccountScreens.kt`、`DataScreens.kt`、`PreferenceScreens.kt`、`LicenseScreen.kt`、`LicenseContent.kt` | `settings`、`account-manage`、`account-username`、`account-password`、`account-create`、`data-manage`、`data-apikey`、`data-import-confirm`、`data-delete-confirm`、`font-size`、`appearance-dialog`、`language-dialog`、许可页（无稿） |
| root | `ui/theme/**`、`ui/components/**`、`screens/ScreenScaffold.kt`、`screens/SettingsWidgets.kt`、`screens/SessionActions.kt`、`screens/DrawerScreen.kt`、`screens/chat/**`、`AppRoot.kt`、`res/values*/strings_*.xml` | 聊天组 + 集成 |

子代理缺组件/缺 token/缺文案时**回 root**（写进汇报），不得自造共享件、不得改 `strings*.xml`。

## 5. 验收清单

- [ ] `testDebugUnitTest` 与 `assembleDebug` 通过。
- [ ] 浅色/深色各一遍；系统字号大/小各一遍（`fontScale` 不能把布局撑坏）。
- [ ] 390dp 宽无横向溢出；长标题/长文件名省略；输入法弹起不遮输入卡。
- [ ] 稿子里的状态齐全：空态、流式、思考中/展开/收起、来源、停止、失败、附件上传中/失败、录音/取消。
- [ ] 换装文件 `grep -rn "MaterialTheme\\."` 为空；`grep -rn "Color(0x" ui/screens` 只剩白/黑等
      允许的语义色（优先进 token）。
- [ ] 交互回归：出口表逐条点一遍；视觉改动没有新增/删除动作。
- [ ] 与 `docs/android/mockups/shots/*.png` 并排看结构/层次/密度一致。

## 6. 已知偏差（先记下，不在换皮里偷偷补功能）

- 12 搜索框：已按稿画出，但功能未接，点击统一提示「当前版本暂不支持」；接入搜索后再改。
- 12 的会话菜单固定在该行下方；最后几行如果下方空间不足，`DropdownMenu` 会翻到上方（系统弹层避让）。
- 状态栏/导航栏图标是系统绘制的，`DeepseekTheme` 只按明暗设置 `isAppearanceLightStatusBars/NavigationBars`，
  不自绘时间、信号、电池；浅色模式必须显示深色图标，深色模式显示浅色图标。
- 40/41 波形是静态刻度；真实音量波形在 C 阶段接 `AudioRecord` 幅度。
- 新到文字的流式淡入未做（C 阶段）。
- 会话重命名/删除确认已改走共享的 `DsConfirmDialog`（2026-12-02 换装时统一），不再有 M3 `AlertDialog`。
- 12 的会话长按菜单用 `DropdownMenu` 定位在手指位置（外框已换 token）；38 的消息长按仍是稿子的固定右下浮卡。
- 引用角标已按稿子 `.cite` 做成浅灰圆角徽标（15dp 高、4 圆角、fill3 底、10sp 等宽数字、抬到基线之上 5dp），
  用 `InlineContent` 画（SpanStyle 的底只能是矩形），整块可点，替代原来的「纯 10sp 上标数字」。

## 7. 2026-12-05 按稿复核后的已知偏差（等真机验收）

这一轮把「上轮并行换装凭印象猜」的地方逐屏对照了 `screens/` 与 `shots/`，已修的主要有：

- **02 两套画法**：首次只有两个描边胶囊动作（`UiState.firstUse`）；日常给当前那台加「当前」
  徽章 + 状态，动作换成 46 高的灰底禁用胶囊「当前使用中」。整宽动作一律胶囊（`.btn-block`），
  不再是「蓝底主按钮 + 12 圆角」。
- **错误行位置**：连接组的失败原因画在出问题的那张卡下面（05/15/17/19/45），
  不再统一顶到内容区最上面；05 的 `InitFailed` 现在会带上「初始化失败，检查存储空间后重试。」。
- **设置页脚**：13 的「chat-deepseek … / 内容由 AI 生成」两行是长页面的最后一块，跟着内容滚，
  不再贴底常驻；设置卡里也不再画稿子没有的行间分隔线。
- **34 字号面板**：通栏贴底（不再左右内缩 18）；预览文字 17/28。
- **其它**：单选圆环按稿改成「1.5 描边 + 10 圆点」；35/36 选项行 56 高、弹窗分隔线 8%；
  03/04/05/08 补上三步卡与「数据目录」行；03–10 的监听/版本/数据目录来自 ipc 真实数据，
  09/10 的「本机维护」带账户数/备份数；14 补「需要准备」组；16/46 补登录页说明；
  28/29/31 的提示与占位文案按稿改。

剩下的偏差（都是**数据/交互层没给**或稿子本身没有的，不在换皮里偷偷补）：

- 02：远程卡在「没有历史远程地址」时不画稿子示例里的 `https://chat.example.com`；
  这是示例地址，不该写进真实界面。
- 02 本机卡的副文案：稿子写「127.0.0.1 · 无需网络」，但本机只提供设备内服务、
  模型调用仍要出网，照抄会误导；改为「127.0.0.1 · 调用模型需联网」。
- 04/05/08 步骤卡：ipc 只报「初始化成功/失败」，不报阶段。04 的第一步「创建数据目录」
  依据 DI 的 `mkdirs()` 已建好；**05 按稿把失败画在第一步**，实际失败也可能发生在第二步
  （数据库打开失败）。等 ipc 报具体阶段后再改成真实进度。
- 09/10「本机维护」的副标题（账户数/备份数）依赖 ipc 管理面登录态：普通 User 或管理面
  未登录时拿不到，行退化为单行，不编数字。
- 18 远程详情的「版本」行缺数据：服务端 `/healthz` 有 version，但 App 的探活只取成功与否，
  这一轮不扩数据层，所以 18 只有「地址 / 账户」两行。19/45 的账户行用断开前最后一份身份补
  （2026-12-05 起）；只有冷启动直接落 45 且本进程从没连过时没有数据源，那一行不出现。
- 20 的账户行在稿子里有 chevron，但出口表里没有账户详情页（行不可点），所以不画箭头。
- 27 的头像上传（2026-12-05 接上）：有服务端头像时显示真实圆形图，右下角 26dp 相机角标是
  **真实入口**（系统图片选择器 → 中心裁正方形 → 128px WebP 0.9 → `PUT /auth/avatar`），
  长按头像可移除；管线对齐 Web `src/utils/avatar.ts`。2026-12-05 修：按压水波纹原来按外层 75dp
  矩形节点画，点一下头像会闪出一个灰色方块；现在点击层只覆盖 72dp 圆形头像并在 `clip` 之后，
  水波纹被裁成圆，相机角标也有自己的圆形点击目标。
- 22 不再画「当前备份目录」那行（稿子没有）；备份目录在 26 里看。
- 26 的备份目录是可编辑字段，保留绝对路径（写回去不能变），只读格（监听/数据目录）
  显示相对 App 私有目录的 `files/...` 写法。
- 31 只留稿子的「胶囊输入 + 确认」：3a-1 自造的「清除已保存的 Key」按钮与「已配置/未配置」
  提示已删（2026-12-05）。换 Key 就是再输一次；有没有 Key 由 30 的 API Key 行说明，31 本身不重复。
- 许可页无稿，2026-12-05 按成熟许可页重做：**按许可证分组**（组标题就是 `MIT License`、
  `Apache License 2.0`…），每行是组件名 + 版本，点开整页读该组件的许可全文
  （`assets/licenses/` 里的原文，离线可读）。页首**没有导语**（真机反馈文字太多，那一整段删了）：
  页面直接从第一个许可证分组开始，GPL 组后面只留一句解释。原先那些「BOM 1.7.6 但 HaliLib 抬到 1.8.2」
  「未修改库本身」「见仓库根目录 THIRD_PARTY_NOTICES.md」之类的开发期备注全部删除——
  读这一页的是用户，不是开发者；仓库里没有「仓库根目录」这种位置可指。GPL 组保留一句
  人话解释（为什么 MIT 的 App 能带 GPL 的库），其余靠原文。
- **确认弹窗（24/25/47）按稿「盖在底页上」**（2026-12-05）：47 以前只画弹窗、后面是空的，
  现在把 13 画在下面；24/25 的底页复用 23 的 `BackupDetailScreen`（同一份代码，不再各画一遍，
  数据没读回来之前不弹窗，避免只有标题没有正文的半截弹窗）。
- **弹窗标题/正文必须块级居中**：`DsText` 默认按内容宽度排版，只写 `textAlign = Center` 时
  文本块仍从卡片左侧 20dp 开始——真机反馈「标题不是居中的」。`DsConfirmDialog` 与 35/36 的
  选项弹窗现在都给标题/正文 `fillMaxWidth()`，`text-align: center` 才真的生效（对回
  `shots/logout-confirm.png`、`shots/data-delete-confirm.png`：标题、正文都居中）。
- **返回栏标题不再压返回键**：稿子 `.settings-appbar` 是 `34px 1fr 34px` 网格，而壳里的标题
  之前不限宽，长标题（许可全文页的组件名）会盖住左侧返回钮。现在标题列左右各留
  34+8dp 的槽、`fillMaxWidth()` + 省略号，居中轴仍是屏幕中心。
- **忙碌态不占一行、不转圈，只改指示灯**：稿子里没有忙碌行/loading 动画，唯一的状态语言是
  `.status-dot.is-busy`（品牌色圆点）。启动/停止/重连时不再插「正在启动…」那一行（它有转圈时是
  自造的，去掉转圈后那行字也没有稿子依据），改为状态卡的**指示灯变品牌色**、按钮保持禁用；
  `BusyRow`/`busyLabel` 与对应的 9 条中英文字符串已删除。04 步骤卡内部的转圈保留（那是稿件步骤卡
  的进行中状态，04 的指示灯本来就是品牌色）。
- **弹窗遮罩只有一层**：平台 `Dialog` 会按主题 `backgroundDimAmount` 再压 60% 暗，与稿子
  `.scrim` 的 32% 叠成近黑（这也是 35/36、32/33 一直偏暗的原因）。`DsModalDialog` 用窗口主题
  `DsDialogTheme`（`backgroundDimAmount = 0`）在窗口创建时就把暗度关掉——显示后再改窗口属性
  会先闪一帧暗底；同时关掉 `decorFitsSystemWindows` 并把窗口铺满，只留稿子那一层 32% 遮罩。
  47 的正文标点也照稿改回逗号（"登录凭据，账户、会话和附件都不会动。"）。
- 35/36 弹窗的遮罩点击/返回取消是系统行为，稿子没画「取消」行，与稿一致。
- **状态卡第一行标签叫「监听」不叫「监听地址」**（03–10 等本机状态卡；26 的表单字段仍是
  「监听地址」，两处不是同一个字符串）。
- **11 空态顶栏不显示标题**：稿件 11 的汉堡与静音之间是空的；「新对话」只作为 37 里标题为空
  的会话兜底，不再填空态顶栏。
- **37 思考折叠箭头三态照稿**：收起 = 右侧箭头；思考进行中展开（5 行窗口）= 竖向双箭头
  `i-expand`（表示窗口内可上下滚）；思考结束后展开全文 = 向右箭头转 90° 的向下单箭头。
- **37 已停止回复的按钮顺序照稿**：已停止生成 → 继续生成 → 复制/朗读/重新生成 → 分支行。
  继续生成是操作行**上方**的独立胶囊按钮（32 高），不在操作行下方。
- **删掉两行稿件里多余/不需要的说明**（2026-12-05）：01 冷启动不再显示「正在启动…」
  （稿子那一屏只有鲸鱼和按钮）；02 服务器选择页底部的「远程服务器需要自行部署和维护。」
  连稿件源码一起删——`screens/server-picker.html` 的 `.picker-notes` 与 `shots/server-picker.png`
  已同步重渲染（`shots/` 是 gitignore 的派生物）。

## 8. 2026-12-05 补的两处「动态期」表现（稿子只有静态中间态）

稿子把 04 的步骤卡画成「第一步已完成、第二步进行中」的静态中间态，把 14 的连接过程
省略成一次点击；真机上如果按真实耗时画，会一闪而过或把转圈画在别处。这两处按稿的语言补了
可读的过渡：

- **04 初始化步骤卡按连续进度播放**：进度 0→2 匀速推 4s（每步 2s，`InitPacing.STEP_MS`），
  04 最短停留 4.5s（`InitPacing.MIN_DISPLAY_MS`，由 `ConnectionController` 兜住；真实初始化更慢时
  以真实为准）。进行中的那一步圆标里是**转圈**（`DsSpinner`，900ms 一圈），到整数时转圈交叉淡成
  **对钩**、下一步开始转圈；两步之间的灰色竖线随进度**平滑长成绿色**（`DsStepsProgressCard`），
  不是一格一格跳。04 只推进前两步，第三步（创建本机账户）在 04 末尾进入「进行中」后交棒给 06，
  它自己的对钩属于 06 提交后的 08，所以 04 上不会伪造第三步完成。
  初始化进行中不响应返回：否则返回事件会排在初始化之后，从 06 退到「未初始化」的 03，和事实矛盾。
- **14 的「正在检查连接」画在地址框上**：转圈 16dp 在框内右侧（`DsField.trailing`），
  框本身用 1.5px 品牌色描边（`DsField.highlight`）；不再用单独一行忙碌提示，
  也不改变字段的禁用/错误语义。转圈是 900ms 匀速旋转（`DsSpinner`），不是静态弧。

- **08 停 2.5s，把第三步的对钩画给人看**：08 落屏时第三步（创建本机账户）刚刚完成，
  以前状态机落屏就 `swap` 09，第三颗对钩等于没出现。现在 `ConnectionController` 在自动前进前
  按 `InitPacing.READY_DISPLAY_MS`（2.5s）停住；08 的步骤卡从进度 2 起步，让第三步先露一下转圈
  （300ms）再交叉淡成对钩（600ms），剩下的时间就是对钩的停留。08 仍然没有返回入口：
  它是一次性完成页，不是可以退回的步骤。

### 8.1 2026-12-05 图标复核

按 `screens/*.html` 里的 `<symbol>` 原路径重画了界面组用到的矢量（之前的转换有几处拿的是聊天组的
小 viewBox 变体，形状/线宽和设置/连接稿件不一致）：

- 地球：设置 13「语言」、02 远程卡、16 登录头、36 语言弹窗改用 24 描边版 `ds_globe_line`
  （聊天里的 `ds_globe` 仍是聊天稿的实心 14 版，不动）；
- chevron：设置行改用 24 描边版 `ds_chevron_line`（聊天的 `ds_chevron_right` 不动）；
- 开源许可：`ds_doc` 改成设置稿的 24 版（含两条内文横线）；聊天气泡上的文件卡改用
  16 版的 `ds_file`（两处本来就不是同一个图标）；
- 主机参数：`ds_sliders` 按稿把横线在圆钮处断开、圆钮改成描边（之前是实心黑点，把线盖住了）；
- 用户：`ds_user` 改用设置稿的 24 描边版（原 16 版来自聊天组，比例/线宽略不同）；
- 02 本机卡副文案：稿子「无需网络」与事实不符，改成「调用模型需联网」。
