# Android 视觉复刻规范

> 唯一事实源是 `docs/android/mockups/screens/` 与 `mockup.css`（`shots/` 是派生截图）；本文把「什么叫复刻」写成可执行判据、token 与检查表，实现细节以 `ui/theme/`、`ui/components/` 为准。状态：设计底座与聊天组已落地，连接/管理/设置/许可四组已换装并复核过一轮「形状/位置/文案」失真，仍待真机逐屏验收。

## 1. 判据

复刻的是**结构、层次、信息密度、状态与语气**，不是像素（Compose 与浏览器的字体度量、行高取整、阴影不同）。判据只有一条：把 390dp 宽的截图和对应 `chat-*.png` 并排，是否像同一套设计语言，且每个元素的来源都能指回稿子的某个 class / token。**假复刻**（review 直接打回）：只改颜色/圆角、尺寸与层次还是 M3 默认；丢稿子里的状态（流式、思考中/展开、停止、失败、上传中/失败、深色）；加稿子没有的按钮或漏掉动作（交互已冻结，视觉阶段只换皮）；每屏自己发明间距/圆角/字号而不用 `DsDimens`/`DsShapes`/`DsType`；用 Material Icons 代替稿子的手抄图标；只做浅色或深色直接反色。

## 2. 设计系统

| 文件 | 内容 |
| --- | --- |
| `ui/theme/DsTokens.kt` | `DsColors`（明暗原始 token）、`DsType`（按用途的字号/行高）、`DsShapes`（按组件圆角）、`DsDimens`（关键尺寸）、`DsGradients`（40/41 渐变） |
| `ui/AppTheme.kt` | `DeepseekTheme` 下发 token；`MaterialTheme` 只做**未换装屏的过渡兜底**，不映射 token |
| `ui/components/DsComponents.kt` | `DsText`、`DsIcon`、`DsIconButton`、`DsTopBar`、`DsSheet`、`DsSheetHeader`、`DsSourceBar`、`DsChipToggle`、`DsSendButton`、`DsAddButton`、`DsAttachmentTile`、`DsWaitDots`、`DsSmallOutlineButton`、`DsSpinner` |
| `ui/components/DsForms.kt` | 连接/管理/设置三组共用：按钮、`DsField`/`DsPillField`、`DsConfirmDialog`、`DsSettingsGroup`/`DsSettingsRow`、`DsChoiceRow`、`DsPill`、`DsNote`、`DsStepsCard`/`DsPrepRow`、`DsFormMessage`、`DsPlaceholder` |
| `screens/ScreenScaffold.kt` | 三组共用页面壳：56dp 返回栏（34 圆钮 + 居中标题）、`groupBg` 页底、18dp 留白、忙碌/错误行 |
| `screens/SettingsWidgets.kt` | 设置组旧接口的薄包装，实现委托给 DsForms |
| `res/drawable/ds_*.xml` | 从稿子 `<symbol>` 转出的 vector；不再用 `ic_*` Material 图标 |

- 换装后的文件里 **grep 不到 `MaterialTheme.`**（只允许出现在 `AppTheme.kt`）；设置卡**不画行间分隔线**，只有弹窗的 `.modal-actions`/`.modal-list` 用 `DsColors.divider`（8%）。
- 颜色/字号/圆角/关键尺寸只从 token/组件取；屏里出现 `Color(0x…)`、`16.sp`、`22.dp` 前先确认它该不该进 token。缺组件/缺 token 补到共享组件/主题，不在屏里自造；同一视觉只能有一个实现。不引入字体文件：稿子 `--font-ui` 是系统 sans（`FontFamily.Default`），等宽用 `FontFamily.Monospace`。行为（滚动、ripple、文本选区、输入法、返回栈、状态机）不动，视觉只换表现层。

### 2.1 色板

`mockup.css` 的 `:root` 与 `prefers-color-scheme: dark` 一一对应到 `DsColors`：`--bg`、`--text/2/3`、`--caption`、`--brand(-soft/-line)`、`--border(-soft)`、`--danger`、`--green`、`--fill/2/3`、`--ink-2/3/4`、`--chip-fill`、`--line`、`--ring`、`--track`、`--tick`、`--dot-mute`、`--green-ink`、`--pending-line`、`--group-bg`、`--card`、`--bubble`；`--ink-*` 与 `--fill-*` 在深色块里整套替换，不要只换 `--text`。`--shadow-composer` 深色为 `none`，浅色按 CSS 三层参数自绘模糊层（`ChatScreen.composerShadow`），不用 `Modifier.shadow`（平台 elevation 阴影偏实，真机反馈偏重）。

### 2.2 字号（用途命名）

`DsType.welcome` 22/30 Medium；`pageTitle` 17/24 SemiBold；`topBar` 16/22 Medium；`body` 16/26；`bubble` 16/24；`row`/`rowMedium` 17/22；`menu` 15.5/22；`button`/`section` 15/20 Medium；`caption` 13/18；`small`/`micro` 12/18、11/15；`thinking` 14/22；`select` 15/23；`sourceTitle`/`sourceSnippet` 16/23 Medium、13/19；`badge` 11/20 Medium；`mono`/`monoSmall` 12.5/18、12/18 Monospace。

### 2.3 关键尺寸

- 顶栏 66（不含状态栏）；图标按钮 44；聊天左右 24、条间距 20、底部 10。用户气泡右贴 16；最大宽度 = 列宽 − 68；内边距 16/10；圆角 22/16/6/22；正文 16/24。
- 思考：条高 34、图标 16、14/22；进行中窗口 110（5 行）、顶边渐隐 10；展开全文段距 10。
- 来源条 30 高胶囊、三个 16 圆标重叠 6、白描边；回复操作 28 圆、图标 16、间距 10。
- 输入卡：24 圆角、1px 描边；输入 16/24；功能行内边距 12；开关 34 高/18 圆角/图标 14；AI 提示（11/16）只在**已有一轮对话**后出现；底部始终预留 24dp；「+」28（图标 30）、发送/停止 28（图标 14）、间距 14；附件瓷砖 76 高。
- 38 菜单宽 220、行 52、圆角 16（位置跟手指，不固定右下）；39 抽屉 540（约 64%）、42 抽屉 474（约 56%）、顶角 24、头 56、关闭 32 圆；12 抽屉宽 310、会话行 50、底部账户行 68；附件已发送 60×54 / 150×54、待发 72×64 / 178×64、移除圆 20；大图查看器固定黑底、关闭是文字按钮（44 高）。

## 3. 屏幕批次

| 批次 | 屏 | 状态 |
| --- | --- | --- |
| 聊天 | 11、37 + 13 张中间态、38、39、40、41、42、43 | 已实现，待真机验收 |
| 抽屉 | 12 | 已实现，待真机验收 |
| 连接 | 01–06、08–10、14、16、18、19、44–47 | 已实现并复核，待真机验收 |
| 管理 | 20–26 | 已实现并复核，待真机验收 |
| 设置 | 13、27–36 | 已实现并复核，待真机验收 |
| 许可 | 无稿 | 按许可证分组、点开读全文 |

本轮消耗抽屉是后加的界面浮层（不是路由、不占 47 张稿编号），沿用同一套 Ds token：浅色为浅灰抽屉底 + 白色圆角卡片，顶部有拖动条；暗色保持同样的「底/卡」层次。

每屏出口以 `docs/android-product.md` §8.1 为准；视觉阶段不改跳转。

## 4. 验收清单

- [ ] `testDebugUnitTest` 与 `assembleDebug` 通过。
- [ ] 浅色/深色各一遍；系统字号大/小各一遍（`fontScale` 不能撑坏布局）；390dp 宽无横向溢出；长标题/长文件名省略；输入法弹起不遮输入卡。
- [ ] 稿子里的状态齐全：空态、流式、思考中/展开/收起、来源、停止、失败、附件上传中/失败、录音/取消。
- [ ] 换装文件 `grep -rn "MaterialTheme\\."` 为空；`grep -rn "Color(0x" ui/screens` 只剩白/黑等允许的语义色（优先进 token）。
- [ ] 出口表逐条点一遍；视觉改动没有新增/删除动作；与 `docs/android/mockups/shots/*.png` 并排看结构/层次/密度一致。

## 5. 已知偏差

先记下，不在换皮里偷偷补功能：

- **12 抽屉**：搜索框已按稿画出但功能未接，点击统一提示「当前版本暂不支持」；会话菜单固定在该行下方，最后几行空间不足时 `DropdownMenu` 会翻到上方；会话长按菜单用 `DropdownMenu` 定位在手指位置；输入法开着时右滑会先收起输入法、再跟手拉抽屉（键盘不会留在抽屉下面）；38 消息长按浮卡同样锚在手指、自动避让屏幕边缘（稿子的右下位置只作样式参考）；`DsConfirmDialog` 已统一替代 M3 `AlertDialog`。
- **系统与动态期缺项**：状态栏/导航栏图标由系统绘制，`DeepseekTheme` 只按明暗设置 `isAppearanceLightStatusBars/NavigationBars`（浅色深图标、深色浅图标）；40/41 波形是静态刻度（真实音量后续接 `AudioRecord` 幅度）；新到文字的流式淡入未做；**引用角标**按稿 `.cite` 做成浅灰圆角徽标（15dp 高、4 圆角、fill3 底、10sp 等宽数字、抬到基线上方 5dp），用 `InlineContent` 画，整块可点。
- **01/02/04/05/08**：02 没有历史远程地址时不画稿子示例 `https://chat.example.com`，本机卡副文案为「127.0.0.1 · 调用模型需联网」（稿子写「无需网络」，与事实不符）；01 冷启动不显示「正在启动…」；04/05/08 步骤卡 ipc 只报成功/失败不报阶段，05 按稿把失败画在第一步（实际失败也可能在第二步）；04 按 `InitPacing.STEP_MS` 每步 2s 连续播放、最短 4.5s，08 停 2.5s 后自动进 09，14 的「正在检查连接」画在地址框上（16dp 转圈在框内右侧）。**09/10「本机维护」**副标题依赖管理面登录态，拿不到时行退化为单行、不编数字。
- **18/19/20/26**：18 的「版本」行缺数据（探活只取成功与否），只留「地址 / 账户」；19/45 账户行用断开前最后一份身份补，冷启动直接落 45 且本进程从没连过时该行不出现；20 账户行稿子里有 chevron 但出口表没有详情页（行不可点），不画箭头；26 备份目录可编辑且保留绝对路径，只读格显示相对 App 私有目录的 `files/...`。**31** 只留稿子的「胶囊输入 + 确认」；**许可页**按许可证分组、每行组件名 + 版本、点开整页读 `assets/licenses/` 原文。
- **确认弹窗与文案**：24/25/47 盖在底页上（47 底下是 13，24/25 底下复用 23），标题/正文块级居中，返回栏标题两侧各留 34+8dp 槽位；忙碌态不占一行、不转圈，只把状态卡指示灯改品牌色；遮罩只有稿子那一层 32%（`DsModalDialog` 用 `DsDialogTheme` 关掉平台暗度）。文案与图标：状态卡第一行标签叫「监听」（26 字段仍叫「监听地址」）；11 空态顶栏不显示标题；37 思考折叠箭头三态照稿；图标按 `screens/*.html` 的 `<symbol>` 原路径重画（设置/连接组 24 描边版，聊天组保留各自变体）。
