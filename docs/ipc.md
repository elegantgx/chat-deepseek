# 本地控制面 IPC（v1）

> 面向桌面 GUI、Android 外壳和自动化 agent 的本机机器接口。传输是 stdio + NDJSON，
> 信封是 JSON-RPC 2.0 形状；stdout 只有协议行，日志只写 stderr。
>
> 边界一句话：**`ipc` 是本地控制面（服务启停、备份、日志、配置投影），只给 GUI/外壳用；
> `/api/v1` 是浏览器数据面（账户、会话、消息、附件、设置），两者不混用。**

## 1. 为什么需要它

桌面 GUI 早年靠解析 CLI 中文输出拿服务状态，文案/列宽/退出码一变就得跟着改，Android 等新外壳
也无法复用。`ipc` 把同一批事实变成结构化 JSON（字段名、类型、错误码固定），并在只读投影外提供受控
写方法：备份、服务启停/安装、日志跟随、配置写入、本机管理面认证与账户管理。认证用与 CLI 同款的
会话文件，但**不替代 HTTP 数据面**，也不承载聊天内容。

## 2. 传输与信封

启动：`chat-deepseek ipc [--data-dir <dir>]`；`--data-dir` 优先级：显式参数 > `CHAT_DEEPSEEK_DATA_DIR` > 二进制同级 `data/`。

- 传输为 **stdio**，一行一个 JSON 文档（NDJSON）；进程不监听端口。
- 空行忽略；单行上限 **1 MiB**（含换行），超长返回 `bad_request` 后继续服务。
- stdin EOF 是正常关闭：处理完在途请求后以退出码 **0** 结束；进程退出码 `0` 正常、`1` 运行错误、`2` 用法错误。
- stdout 只写协议行，日志/错误说明都写 stderr；每个请求并发处理，响应可能乱序，**客户端必须按 `id` 匹配**；每行完整、加锁、立即 flush。
- 写方法两两串行（`service.*`、`backup.*`、`auth.*`/`account.*`、`config.set` 各有锁），但两个并发写请求谁先执行不保证；客户端应等一个写请求的响应再发下一个，不要当队列堆进管道。
- 事件（无 `id` 的 `event.*` 通知）与响应共用 stdout 锁，不会半行交错。

请求 `{ "jsonrpc": "2.0", "id": 1, "method": "system.status", "params": {} }`；成功 `result`、失败 `error`、事件 `method` + `params` 无 `id`。

- `jsonrpc` 必须是字符串 `"2.0"`；`method` 必须是非空字符串；`id` 原样回显（数字或字符串），缺失 `id` 的合法请求执行但不响应。
- 无法解析的 JSON 返回 `bad_request`（`id` 为 `null`），服务不退出；未知方法（含误发 `event.*`）返回 `not_found`。
- 只读方法忽略 `params`；写方法只解析自己声明的字段，未知字段忽略（向前兼容）。

## 3. 错误码

错误码是字符串，调用方按字符串匹配；`message` 只用于诊断，**不要解析它做逻辑判断**（中文，尽量与 CLI 文案一致）。

| code | 含义 | CLI 退出码 |
| --- | --- | --- |
| `bad_request` | JSON 坏、信封字段非法、请求行超长、写方法参数非法或路径穿越 | 2 |
| `internal` | 读写配置/备份目录/文件/数据库等本机内部错误 | 1 |
| `unauthenticated` | 未登录、登录过期，或 `auth.login` 凭据错误 | 3 |
| `permission_denied` | 已登录但权限不足（账户操作、组管理） | 4 |
| `not_found` | 方法不存在；备份文件不存在；账户不存在 | — |
| `conflict` | 资源冲突（用户名被占用；`auth.setup` 时已有活动 Owner） | 1 |
| `unavailable` | 依赖的服务/能力不可用（服务运行中不能备份、systemd/journalctl 不可用、服务操作并发冲突、未初始化） | — |

错误对象只有 `code`、`message` 两个字段。

## 4. 方法

### 4.1 `system.status`

探测配置的监听地址，返回版本、数据目录与服务状态；不需要参数，不读数据库、不写文件。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `version` / `dataDir` | string | 构建版本、数据目录绝对路径 |
| `service.state` | `running` \| `stopped` \| `unknown` | 300ms 内 TCP 探测结果；`unknown` = 无法探测（地址非法、DNS 失败），不靠 PID/systemd 猜 |
| `service.listen` | string | 实际监听地址；配置 `:0` 时为内核分配、子进程自报的端口 |
| `service.source` | `"probe"` | 状态来源固定为 TCP 探测 |
| `service.installed` / `service.supported` | bool | systemd 用户单元是否已安装 / 平台是否有可用 systemd（不可用平台恒 `false`，读取失败也保守返回 `false`，原因只写 stderr） |
| `service.mode` | `process` \| `systemd` \| `none` | 谁在管：ipc 托管着 `serve` 子进程 / 无子进程且 unit 已装 / 两者都无 |
| `service.linger` | bool | 是否开启 linger（读不到恒 `false`，不报错） |

- `installed`/`supported` 与 `state` 正交：`supported && !installed` 仍显示「已停止」并允许本地进程启动（§4.8）；`supported=false` 只禁用安装入口。
- `mode` 只看进程/单元归属，不按端口反推，与 `state` 正交；`mode:"process"` 且 `state:"starting"` 合法。
- 通配地址探测回环：`0.0.0.0` → `127.0.0.1`，`::` → `::1`，空主机名 → `127.0.0.1`。

### 4.2 `system.capabilities`

客户端启动时先调用，确认协议版本与可用方法。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `platform` | string | Go `runtime.GOOS`（`linux`/`windows`/`darwin`） |
| `methods` | string[] | 实际注册的方法名，顺序稳定；与注册表同源 |
| `ipcVersion` | number | 控制面契约版本；本版为 `1` |
| `features.{systemd,ssh,autostart,backup,service}` | bool | `systemd/ssh/autostart` 固定 `false`（不表示方法不存在）；`backup`/`service` 固定 `true` |

本版方法：`system.status`、`system.capabilities`、`config.get`、`config.set`、`backup.list|create|restore|delete`、
`service.start|stop|restart|logs|install|uninstall`、`auth.whoami|login|setup|logout`、
`account.list|add|password|delete`。`features` 不新增认证/账户开关：对应方法始终注册，按会话与权限返回结构化错误。

### 4.3 `config.get`

`config.json` 的只读投影，外加数据目录与版本。**不返回任何密钥、密码或 Cookie**；`publicUrl` 是公网地址，会原样返回。

| 字段 | 说明 |
| --- | --- |
| `dataDir` | 数据目录绝对路径 |
| `listen` | 监听地址，缺省 `127.0.0.1:8090` |
| `publicUrl` | `public_url` 的投影；未设置时为空串 |
| `apiOrigin` | DeepSeek API 源地址，缺省 `https://api.deepseek.com` |
| `backupDir` | 备份目录绝对路径，未配置为 `<dataDir>/backups` |
| `version` | 构建版本 |

### 4.4 `backup.list`

列出备份目录里的归档（与 `chat-deepseek backup list` 同源）。`backups` 为 `[]` 而非 `null`；
每项 `{file, path, size, mtime}`（`mtime` 为 RFC 3339 带时区偏移）；`dir` 是备份目录绝对路径。
只识别普通文件形式的 `.zip`，目录不存在返回空数组而不是错误。

### 4.5 `backup.create`

把数据目录打包成 ZIP，不需要参数；结果 `{file, path, size}`，文件名 `chat-deepseek-YYYYMMDD-HHMMSS.zip`。
前置条件同 CLI：数据目录必须有 `chat.db`（否则 `not_found`）；服务运行中或存在 `chat.db-wal`/`chat.db-shm`
时返回 `unavailable`（「服务运行中，备份已暂停」）；备份目录按 `config.json` 的 `backup_dir` > `<dataDir>/backups`。

### 4.6 `backup.restore`

用备份覆盖 `config.json`、`chat.db`、`master.key` 和 `files/`。参数 `{file}` 且必须是**备份目录内的普通 `.zip`
文件名**：含 `/`、`\`、绝对路径、`..`、符号链接或空字节一律 `bad_request`；不存在 `not_found`；非法 ZIP
或没有 `chat.db` 为 `bad_request`。结果 `{ok:true, restored:string[]}`。服务运行中或存在 WAL 时返回
`unavailable`（「服务运行中，恢复已暂停」），不绕过 WAL 检查。

### 4.7 `backup.delete`

删除备份目录内的一个归档；参数与校验同 §4.6，结果固定 `{"ok":true}`。删除不修改数据目录，不要求服务停止。

### 4.8 `service.start`

启动服务，不需要参数。**不安装 systemd 也能用**：unit 已安装走 systemd 用户级逻辑；否则由 ipc 自己托管
`serve` 子进程。systemd 只是可选的开机自启增强。结果 `{state: running|starting, pid, listen}`（查不到 pid 为 0）。

- 启停/重启同一时刻只允许一个在途操作，并发返回 `unavailable`（「服务操作正在进行，请稍候」）。
- 本地模式最多等 **8 秒** TCP 探测：通过返回 `running`，进程活着但未监听返回 `starting`；响应不带 `mode`，下一次 `system.status` 可见。
- **动态端口**：`config.listen` 为 `127.0.0.1:0` 时端口由内核分配，ipc 从子进程启动输出解析真实地址（CLI 契约的启动前缀 `chat-deepseek 正在监听 <addr>`，也作为 `event.service.log` 发出），此后 `service.start`/`restart`/`status` 的 `listen` 都是实际地址；这种配置不做端口占用预检查。
- 监听地址已被别的进程占用（探测 running 但 ipc 无子进程、unit 也未装）返回 `unavailable`，不盲目 spawn；子进程启动即失败/提前退出也返回 `unavailable`，message 带最后几行输出。
- 子进程每行输出立即转成 `event.service.log`（§5），启动阶段的报错也能在页面看到。

### 4.9 `service.stop`

停止服务，不需要参数。成功 `{"state":"stopped"}`，失败 `unavailable`。

- **不留孤儿靠 stdin EOF，不靠信号**：父进程一死内核关掉管道写端，ipc 读到 EOF 走优雅退出并回收 `serve`；`am force-stop`、LMK 的 SIGKILL 都会触发 EOF。`Pdeathsig` 只在 ipc 自己被 SIGKILL 时兜底。
- 本地进程模式：先 `SIGTERM`，最多等 **5 秒**，超时 `SIGKILL`，确认退出后清登记并返回 `stopped`（`mode` 变 `none`）；登记过但进程已自己退出同样清理。判断依据是 ipc 的子进程登记，不是端口探测——别的进程占端口不会被当成「我们的进程已停」。
- 无本地子进程时走 `systemctl --user stop`；平台有 systemd 但 unit 未装 → `unavailable`（服务未安装）；平台没有 systemd（Android/Windows）→ 直接 `{"state":"stopped"}`（把「不支持 systemd」当错误只会让用户看到无法处理的报错）。
- 停止后日志跟随结束，本地缓冲仍保留到 ipc 退出。

### 4.10 `service.restart`

重启服务，字段同 `service.start`。本地进程模式先按 §4.9 停再按 §4.8 拉起（同一套等待与错误处理）；
无本地子进程走 `systemctl --user restart`；平台没有 systemd 时退化为拉起本地子进程；都没有返回 `unavailable`。

### 4.11 `service.logs`

读取服务最近 N 行日志。参数 `{tail}`：默认 `200`，正整数，超过 `5000` 按 `5000` 读取并返回 `truncated:true`。
结果 `{lines: string[], truncated: bool}`，`lines` 从旧到新，没有日志时 `[]`。

- 日志源按「当前谁在管」选择：有活着的本地子进程 → 只读 ipc 内存缓冲（最多 2000 行）；无活进程但 unit 已装 → 只读 journal（`journalctl --user -u chat-deepseek.service`），本地缓冲不会截胡；无活进程且 unit 未装 → 读本地缓冲历史；`Status` 查询失败时保守优先本地缓冲，空再走 journal。
- 每行格式固定 `HH:MM:SS LEVEL message`，两种源一致：时间取 journal 的 `__REALTIME_TIMESTAMP` 或本地输出被读到的时刻（本地时区）；`LEVEL` 由 syslog `PRIORITY` 映射，或识别本地进程 slog 的 `level=` token（`DEBUG` 归 `INFO`，并从消息删掉该 token），没有 token 时按流回退（stdout → `INFO`，stderr → `ERROR`）；消息中的换行/空行折叠成 `/`。
- 单元未装且本地无缓冲时返回空数组，不读 journal 残留、不开启事件跟随；`journalctl` 不可用时返回 `unavailable`，不伪造空日志。
- 探测到服务在跑且 unit 已装时会顺带开启 `event.service.log` 跟随；读取是快照，实时追加走事件，不要轮询做 tail。

### 4.12 `auth.whoami`

读取当前 ipc 进程的登录态，不需要参数；未登录不是错误。返回 `{authenticated, initialized, username?, groups?, expiresAt?}`。
`initialized` 表示数据目录里是否已有活动 Owner，客户端据此区分「首次使用」和「只是没登录」；它是只读检查，
不创建数据库，读失败保守返回 `false`。`groups` 是规范组名（`User`/`Admin`/`Owner`），基础 `User` 始终存在；
客户端按最高权限组展示角色，不依赖数组顺序。

- 登录态与 CLI 共用运行时目录与会话文件格式（`version` 固定 `1`，权限 `0600`），但文件归属当前 ipc 进程：桌面端按 `PID` + 进程启动时间命名（读不到时用进程内随机标识），进程退出后登录态自然失效，同一台机器可并存多个 ipc 各自登录。
- **Android 例外**：应用进程没有可写 `$HOME`，会话文件固定放 `<data-dir>/sessions/ipc.json`（该目录不进备份；里面是明文 token）。固定名字让登录态跟数据目录走；`Serve` 在 stdin EOF 时**不吊销、不删文件**（桌面端退出会 best-effort 吊销），过期仍由 `expires_at` 与数据库会话拦住，`auth.logout` 仍会删。
- 会话有效期 **12 小时**，滑动续期：每次授权成功的请求都把会话推到当前时间 + 12h，`auth.whoami` 返回新的 `expiresAt`。

### 4.13 `auth.login`

用账户密码建立当前 ipc 进程的登录态；成功后返回与 `auth.whoami` 已登录时相同的形状。

| 参数 | 说明 |
| --- | --- |
| `username` | 去除首尾空白后不能为空 |
| `password` | 明文密码，只用于本次校验；超过 1024 字节 `bad_request` |

- 只有 `Admin` 或 `Owner` 能登录（同 CLI `login`）；`User` 返回 `permission_denied`（「该账户没有 CLI 管理权限」）。
- 有效期 12 小时、滑动续期；同一进程重复登录会吊销旧会话并替换会话文件。明文 token 只写会话文件（`0600`），数据库只存 SHA-256；密码、token 不进日志与错误 message。
- 凭据错误返回 `unauthenticated`，message 区分「账户不存在」「密码错误」「账户已被禁用」。

### 4.14 `auth.setup`

创建数据目录里的第一个 `Owner` 并建立当前 ipc 进程的登录态（对应 CLI `setup`）。参数 `username`（1–64 个字母、数字或 `.` `_` `-`）、`password`（8–1024 字节）。

- **只允许在没有活动 Owner 时调用**，否则 `conflict`（「这个数据目录已经有用户了；请直接登录」）；存在用户但无活动 Owner 时仍允许（等价重新初始化）。
- 数据库不存在时由本方法创建；成功返回形状同 `auth.login`，`initialized` 固定 `true`，并写会话文件。参数非法 `bad_request`；写库/写会话失败 `internal`（写会话失败时账户可能已创建，客户端应重新 `auth.whoami` 确认，不要反复提交）。

### 4.15 `auth.logout`

吊销当前 ipc 进程的登录会话并删除会话文件；不需要参数，幂等（未登录也成功），结果 `{"ok":true}`。
数据库不可用时仍尽力删除本地会话文件；登录态在进程内立即失效。

### 4.16 `account.list`

列出全部账户，需要 `Admin` 或 `Owner`，不需要参数。返回 `accounts`（按用户名排序，没有时 `[]`）：
每项 `{id, username, groups, disabled, createdAt, self}`。返回里没有密码哈希、token 或密钥。

### 4.17 `account.add`

创建账户，需要 `Admin` 或 `Owner`。参数 `username`（1–64 个 ASCII 字母、数字或 `.` `_` `-`）、
`password`（8–1024 字节）、可选 `groups`（省略或空数组合法默认 `["User"]`）。

- 组名大小写不敏感，输出与保存用规范名。**指定非空 `groups` 就需要 Owner**（即使只写 `["User"]`）；Admin 只能创建普通 `User`，否则 `permission_denied`。
- 用户名已存在（大小写不敏感）`conflict`；用户名/密码/组名非法 `bad_request`。结果 `{"ok":true}`。

### 4.18 `account.password`

重置账户密码，需要 `Admin` 或 `Owner`。参数 `{username, password}`（新密码 8–1024 字节）。
非 Owner 只能操作权限**严格更低**的账户，否则 `permission_denied`（「只有 Owner 可以操作 <username> 账户」）。
成功后吊销目标账户的**全部**登录会话；重置自己的密码会让当前 ipc 立即退出登录。目标不存在 `not_found`。

### 4.19 `account.delete`

删除账户，需要 `Admin` 或 `Owner`。参数 `{username}`；权限规则同 §4.18。不能删除当前会话账户
（先 `canOperate` 再查 self）。方法没有确认参数，GUI/外壳需自己先让用户确认。与 CLI 一致：删除账户
**不会**自动删除其附件文件。

### 4.20 `config.set`

写入 `config.json`，**不需要登录**（同 CLI `config set`）。参数至少给一个：`listen`（`host:port`，空值非法）、
`publicUrl`（`http(s)://` URL，不能带查询/片段；空字符串清除）、`backupDir`（绝对路径，空字符串清除并回落到
`<dataDir>/backups`）、`apiOrigin`（`http(s)://` URL，不能带查询/片段，空值非法）。
读取现有配置 → 合并四个允许字段 → 原子写回，未知字段保持原样。`listen`/`publicUrl`/`apiOrigin` 改后需重启
`serve` 生效，`backupDir` 下次备份生效。校验失败 `bad_request` 不留半写文件；读写失败 `internal`。返回同 `config.get` 的投影。

### 4.21 `service.install`

安装用户级 systemd unit，不需要登录（同 CLI `service install`）。参数：可选 `force`（覆盖已有 unit，对应 `--force`）、
`enable`（安装时 `systemctl --user enable`，对应 `--enable`），默认都 `false`。结果 `{ok:true, unitPath, enabled, warnings}`，
`enabled` 表示是否真的执行了 enable，`warnings` 为用户可见提示（如未开启 linger），没有时 `[]`。

- 始终 `ScopeUser`；不支持 `--system`/`--disable`。unit 已存在且未 `force` 时返回 `unavailable` 并带 CLI 同款提示；`force:true` 覆盖并重新 `daemon-reload`。安装成功**不会自动启动**服务，需再调 `service.start`。
- `force`/`enable` 非布尔值（`null` 除外）`bad_request`（message 以字段名开头），不写 unit；非 Linux、无 systemd、找不到 `systemctl` 或数据目录未初始化 → `unavailable`。与其它服务操作共用同一把信号量。
- `warnings` 的中文由 `internal/service` 维护，客户端直接展示，不要解析。

### 4.22 `service.uninstall`

停止并删除用户级 systemd unit，不需要参数、不需要登录，结果 `{"ok":true}`。幂等（unit 本来不存在也成功）；
不修改数据目录、`config.json` 或数据库；非 Linux / 无 systemd / `systemctl` 失败返回 `unavailable`；与其它服务操作共用信号量。

## 5. 事件

当前只有一种事件：`{"jsonrpc":"2.0","method":"event.service.log","params":{"line":"...","stream":"stdout"}}`。

| 字段 | 说明 |
| --- | --- |
| `params.line` | 一行日志，格式固定 `HH:MM:SS LEVEL message`，与 `service.logs` 快照同源 |
| `params.stream` | `stdout` \| `stderr`；本地进程模式按子进程真实输出流，journal 记录能识别 `_STREAM_ID=stderr` 时为 `stderr`，否则按 `stdout` |

- 事件没有 `id`；客户端按 `method` 分发，不要和响应混在同一个 `id` 匹配表里；事件可能出现在任意两条响应之间（包括触发它的方法响应之前）。
- 来源：systemd 模式跟随 journal 追加；本地进程模式在 `service.start`/`restart` 拉起子进程后逐行转发，`line` 与快照完全一致。
- 事件是尽力而为的观测通道：journal 不可用、本地输出扫描失败只写 stderr，不影响启动请求。停止/重启服务、stdin EOF 或进程退出都停止跟随；本地模式 ipc 退出会连同子进程回收。

## 6. 版本号策略

- `system.capabilities.ipcVersion` 是控制面契约版本，本版为整数 `1`。
- **向后兼容的增量**（新增方法、新增字段、新增错误码）不升 `ipcVersion`；客户端必须忽略不认识的字段/方法。
- **破坏性变更**（删除/重命名方法或字段、改变字段含义、改变错误码语义）升主版本。
- 客户端先调 `system.capabilities`：`ipcVersion > 1` 时提示升级外壳或降级使用。`version` 是产品版本，与 `ipcVersion` 独立，不要用它判断协议能力。

## 7. 与 `/api/v1` 的分工

| | `ipc`（本地控制面） | `/api/v1`（数据面） |
| --- | --- | --- |
| 传输 | 本机 stdio，NDJSON | HTTP/JSON + SSE |
| 使用者 | 桌面 GUI、Android 外壳、本机脚本/agent | 浏览器 Web 客户端 |
| 身份 | 继承启动它的操作系统用户；管理员登录用 CLI 同款会话文件 | Cookie 会话 + 内存 CSRF |
| 能力 | 状态、能力、配置读写、备份、服务启停/安装/卸载与日志、认证与账户管理 | 账户、会话、消息、附件、设置、Key |
| 网络暴露 | 不监听端口 | 按 `listen`/反向代理暴露 |
| 错误 | 字符串错误码 | HTTP 状态码 + JSON 错误 |

- **ipc = 本地控制面 + GUI；HTTP = 浏览器数据面；两者不混用。** GUI 不拼 CLI、不解析中文，也不通过 HTTP 调管理操作。
- `ipc` 会写备份目录、恢复数据目录、写 `config.json`、安装/卸载 unit，并可创建/改密/删除账户；密码只出现在 `auth.login`/`auth.setup`/`account.*` 的请求参数里，不落盘、不写日志。它**不写聊天数据、不传 API Key**，不是第二个业务 API。
- `account.*` 权限与 CLI `user ...` 一致；`config.set`、`service.install/uninstall` 与 CLI 对应命令一样**不要求登录**。浏览器仍只走 `/api/v1`。
- 需要新增写能力时先加方法并同步本文档；新增方法属于向后兼容增量，不升 `ipcVersion`。

## 8. 已知限制

- `service.*` 有两条路径：unit 已装走 systemd 用户级实现；否则由 ipc 托管 `serve` 子进程（本地进程模式）。本地模式只在 ipc 进程生命周期内有效，ipc 退出会回收子进程，重启后 `mode` 回到 `none`（除非已装 unit）——这也是它与 systemd 的核心区别。
- 本地模式不写日志文件，缓冲只在内存（约 2000 行），ipc 退出即丢；需要长期留存请安装 systemd unit。
- 本地子进程输出超过单行上限（1 MiB）时该流扫描停止并只写 stderr；正常 `serve` 输出不会触发。
- `pid` 在 systemd 模式来自 `systemctl show MainPID`、本地模式是子进程 pid，拿不到时是 `0`（客户端按未知处理）。`service.logs` 的 systemd 模式依赖 `journalctl`；journal 通常无法可靠区分 stdout/stderr，systemd 模式下 `params.stream` 可能统一为 `stdout`，字段保留是为了两条路径共用。
- `backup.restore` 成功返回归档里恢复到数据目录的条目名，不是内容或校验和；不校验归档与当前产品版本的兼容性（同 CLI）。登录态 TTL 12 小时、每次授权成功的请求续期；ipc 进程退出时主动清理本进程会话，新进程找不到旧进程的文件，多个 ipc 实例各自独立登录；只有 Admin/Owner 能 `auth.login`。
- `auth.setup` 只在没有活动 Owner 时可用，不能给已初始化目录加账户或重置密码（走 `auth.login` + `account.*`）；`account.delete` 没有二次确认参数；基础 `User` 组始终存在，组数组通常形如 `["User","Owner"]`。
- `config.set` 支持 `listen`/`publicUrl`/`backupDir`/`apiOrigin`，`publicUrl` 与 `backupDir` 可用空串清除，不能清空 `listen`/`apiOrigin`；能调用 ipc 的操作系统用户即可改配置或安装/卸载用户级 unit。`service.install` 只装用户级 unit，默认不设开机自启（传 `enable:true`），默认不覆盖已有 unit（`unavailable`），需要时传 `force:true` 或先 uninstall。
