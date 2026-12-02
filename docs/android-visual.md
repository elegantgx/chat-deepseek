# Android 视觉复刻规范（3a-2）

> 状态：2026-12-02 起执行。A 底座与聊天组（11/37 + 38/39/40/41/42/43 + 12 抽屉）已落地，
> 等真机验收；连接/管理/设置/许可仍待换装。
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
| `ui/components/DsForms.kt` | 连接/管理/设置三组共用：`DsPrimaryButton`/`DsSecondaryButton`/`DsGhostButton`/`DsDangerButton`、`DsField`/`DsPillField`、`DsConfirmDialog`、`DsSettingsGroup`/`DsSettingsRow`/`DsSettingsDivider`、`DsChoiceRow`、`DsPill`、`DsFormMessage`、`DsPlaceholder` |
| `screens/ScreenScaffold.kt` | 三组共用页面壳（已换装）：56dp 返回栏（34 圆钮 + 居中标题）、`groupBg` 页底、18dp 留白、忙碌/错误行；`PlainScreen` 给 01 用。root 所有，子代理只读 |
| `screens/SettingsWidgets.kt` | 设置组旧接口的薄包装（`SettingsGroup`/`SettingsRow`/`FormField`/`ConfirmDialog`…），实现已委托给 DsForms；root 所有 |
| `res/drawable/ds_*.xml` | 从稿子 `<symbol>` 转出的 vector；不再用 `ic_*` Material 图标 |

规则：

1. 换装后的文件里 **grep 不到 `MaterialTheme.`**（`MaterialTheme` 只允许出现在 `AppTheme.kt`）。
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
`--shadow-composer` 深色为 `none`；Compose 用 `Modifier.shadow` 只在浅色加。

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
| 聊天 | 11、37 + 13 张中间态、38、39、40、41、42、43 | 已实现，待真机验收：输入卡浅色投影（3dp，深色 none）；42 高度按内容走（单条来源就只占一条，长了封顶 474 并在抽屉内滚）；39/42 抽屉头 ✕ 32dp、右边距 16dp、与标题同轴；思考标题不加按压灰层 |
| 抽屉 | 12 | 已实现：横向拖动**跟手**（进度 0–1，松手按速度/阈值吸附），**抽屉自身 -310dp→0 滑入**，聊天页连续 translateX + scale .95（绕屏幕中心，可见左缘 321.75dp）+ **固定 24 圆角**；页面层是**整屏 fillMaxSize**，位移/缩放/圆角/投影全在 `graphicsLayer` 的绘制阶段读进度（动画每帧只失效绘制、不重组 ChatScreen）；**非主窗口区域有一层蒙版**（抽屉上、页面卡片下，0.20 起步），蒙版与卡片投影都随拉开变浅（投影拖动中约 20dp → 全开仍保留 10dp 环影）、页面内容按稿子压到 50%；松手吸附用 spring 并带拖动末速度（猛拉一下顺着方向走完，不再先停住再走）；搜索框点击提示「当前版本暂不支持」；搜索下方按「今天 / 昨天 / N 天前」分组；**只有选中行**画 ⋯（可点开菜单、不显示 ripple 圆影），长按或点整行都作用在该行，长按行变灰、菜单固定在该行下方（重命名铅笔 / 删除红垃圾桶）；底部账户行是左右 12、底 8 的圆角卡片，按下反馈也被裁成圆角卡片（不再是横穿抽屉的灰条），整卡可点进设置 |
| 连接 | 01–06、08–10、14、16、18、19、44–47 | 已实现（`ConnectScreens.kt`），待真机验收；04/05/08 的初始化步骤卡缺文案未画 |
| 管理 | 20–26 | 已实现（`AdminScreens.kt`），待真机验收 |
| 设置 | 13、27–36 | 已实现（`SettingsScreen.kt` / `AccountScreens.kt` / `DataScreens.kt` / `PreferenceScreens.kt` / `LicenseScreen.kt`），待真机验收 |
| 许可 | 无稿纯文本页 | 保留现有排版，随设置组 |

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
- 会话重命名/删除确认仍是 M3 `AlertDialog`；设置批次统一换。
- 12 的会话长按菜单用 `DropdownMenu` 定位在手指位置（外框已换 token）；38 的消息长按仍是稿子的固定右下浮卡。
- 引用角标已按稿子 `.cite` 做成浅灰圆角徽标（15dp 高、4 圆角、fill3 底、10sp 等宽数字、抬到基线之上 5dp），
  用 `InlineContent` 画（SpanStyle 的底只能是矩形），整块可点，替代原来的「纯 10sp 上标数字」。

## 7. 2026-12-02 三组并行换装后的已知偏差（等真机验收，不在换皮里偷偷补动作）

- 连接组：04/05/08 的 `.steps-card`（初始化三步）缺三条文案未画；07/15 的字段下红字改由
  `ScreenScaffold` 顶部错误行承担；05/45 卡片下的失败说明同样由顶部错误行承担；02 当前态按钮
  在交互冻结下仍可点（只用徽章/描边表达当前）；08 保持 `back=false`。
- 管理组：24 的恢复确认正文缺「这个备份」措辞（现有 `android_restore_body`）；21 的三个胶囊输入
  用 placeholder 承担 label；22 的备份目录、26 的版本号是真实数据、稿子没画但保留。
- 设置组：31 的 placeholder 用 "sk-…"（缺「输入 API Key」）；34 的 `.fontpanel` 挂在
  `ScreenScaffold.footer` 槽里、左右内缩 18（稿子通栏贴底做不到）；34 多一句「跟随系统」说明；
  35/36 弹窗只有确认行（取消走遮罩/系统返回）；27 的相机角标未画（本轮无头像上传动作）。
- 通用：`DsNote` 自带 24dp 上边距，壳内容列还有 12dp 间距，叠成 36（稿 24）；
  个别屏内间距还没进 `DsDimens`。
