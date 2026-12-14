/**
 * 桌面端与 `internal/ipc` 共用的数据结构。
 * 字段名就是契约，不要重命名；方法清单与错误码见 docs/ipc.md。
 *
 * 这里只放类型：主进程、preload、渲染层都能引用，且不会进产物。
 */

/** 服务探测三态；`starting` 只出现在 start/restart 的返回里 */
export type ServiceState = 'running' | 'stopped' | 'starting' | 'unknown'

/**
 * 服务当前由谁托管，与 TCP 探测的 `state` 正交：
 * - `process`：ipc 托管着本地 serve 子进程（不装 systemd 的默认形态）；
 * - `systemd`：没有本地子进程，但 systemd 用户单元已安装（单元可能运行也可能停止）；
 * - `none`：既没有本地子进程，也没有安装的单元。
 */
export type ServiceMode = 'systemd' | 'process' | 'none'

export interface SystemStatus {
  version: string
  dataDir: string
  service: {
    state: ServiceState
    listen: string
    source: 'probe'
    /** 管理方式；`state` 是端口探测结果，两者不能互相推断 */
    mode: ServiceMode
    /** systemd 用户单元是否已安装；不可用平台恒为 false */
    installed: boolean
    /** 当前平台是否有可用的 systemd 用户管理器 */
    supported: boolean
    /** loginctl 的 linger 是否开启；未开启时注销后 systemd 用户服务会停止 */
    linger: boolean
  }
}

/** 可由 GUI 修改的 config 字段；字段表在 settings/config-fields.ts */
export type ConfigFieldKey = 'listen' | 'publicUrl' | 'backupDir' | 'apiOrigin'

/** config.json 的 GUI 投影；可编辑字段由 ConfigFieldKey + 字段表定义 */
export type ConfigProjection = {
  dataDir: string
  version: string
} & Record<ConfigFieldKey, string>

/** `config.set` 只提交改过的字段；后端按字段合并 */
export type ConfigPatch = Partial<Record<ConfigFieldKey, string>>

/**
 * 数据目录是桌面端自己的启动参数，不属于 ipc 投影：
 * `current` 是本次启动真正传给 Go 的目录，保存新值要重启应用才生效。
 */
export interface DataDirState {
  current: string
  saved: string
  envOverride: string | null
  restartRequired: boolean
}

export interface BackupEntry {
  file: string
  path: string
  size: number
  /** RFC 3339，带本地时区偏移 */
  mtime: string
}

export interface BackupList {
  backups: BackupEntry[]
  dir: string
}

export interface BackupCreated {
  file: string
  path: string
  size: number
}

export interface BackupRestored {
  ok: true
  restored: string[]
}

/** 账户组是固定枚举，rank 由低到高：User < Admin < Owner */
export type AccountGroup = 'User' | 'Admin' | 'Owner'

export interface AccountRow {
  id: string
  username: string
  groups: AccountGroup[]
  disabled: boolean
  /** RFC 3339 */
  createdAt: string
  /** 是否就是当前登录的账户；删除与改密码要据此禁用 */
  self: boolean
}

export interface AccountList {
  accounts: AccountRow[]
}

/** `auth.whoami` / `auth.login` / `auth.setup` 的结果：未登录时不带账户字段 */
export interface AuthState {
  authenticated: boolean
  /** 数据目录里是否已有活动 Owner；false 表示首次使用，应引导创建第一个用户 */
  initialized: boolean
  username?: string
  groups?: AccountGroup[]
  /** 会话过期时间，RFC 3339 */
  expiresAt?: string
}

export interface ServiceStartResult {
  state: 'running' | 'starting'
  pid: number
  listen: string
}

export interface ServiceStopResult {
  state: 'stopped'
}

/** `service.install` 的结果；warnings 是用户可见提示（例如 linger 未开启），没有时是 [] */
export interface ServiceInstallResult {
  ok: true
  unitPath: string
  /** 安装时是否成功执行了 enable（开机自启） */
  enabled: boolean
  warnings: string[]
}

export interface ServiceLogsResult {
  lines: string[]
  truncated: boolean
}

/** `event.service.log` 的 payload */
export interface ServiceLogEvent {
  line: string
  stream: 'stdout' | 'stderr'
}

export interface OkResult {
  ok: true
}
