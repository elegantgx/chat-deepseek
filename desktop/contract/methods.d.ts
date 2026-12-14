import type {
  AccountGroup,
  AccountList,
  AuthState,
  BackupCreated,
  BackupList,
  BackupRestored,
  ConfigPatch,
  ConfigProjection,
  DataDirState,
  OkResult,
  ServiceInstallResult,
  ServiceLogsResult,
  ServiceStartResult,
  ServiceStopResult,
  SystemStatus,
} from './types'

/**
 * ipc 方法 → 参数/结果。页面只认这张表，不再手写 `as XxxResult`。
 * 新增方法时同时改这里与 docs/ipc.md；漏一处会在 `tsc` 暴露。
 */
export interface MethodMap {
  'system.status': { params: undefined; result: SystemStatus }

  'config.get': { params: undefined; result: ConfigProjection }
  'config.set': { params: ConfigPatch; result: ConfigProjection }

  'backup.list': { params: undefined; result: BackupList }
  'backup.create': { params: undefined; result: BackupCreated }
  'backup.restore': { params: { file: string }; result: BackupRestored }
  'backup.delete': { params: { file: string }; result: OkResult }

  'service.start': { params: undefined; result: ServiceStartResult }
  'service.stop': { params: undefined; result: ServiceStopResult }
  'service.restart': { params: undefined; result: ServiceStartResult }
  'service.logs': { params: { tail: number }; result: ServiceLogsResult }
  'service.install': {
    params: { force?: boolean; enable?: boolean }
    result: ServiceInstallResult
  }
  'service.uninstall': { params: undefined; result: OkResult }

  'auth.whoami': { params: undefined; result: AuthState }
  'auth.login': { params: { username: string; password: string }; result: AuthState }
  'auth.setup': { params: { username: string; password: string }; result: AuthState }
  'auth.logout': { params: undefined; result: OkResult }

  'account.list': { params: undefined; result: AccountList }
  'account.add': {
    params: { username: string; password: string; groups?: AccountGroup[] }
    result: OkResult
  }
  'account.password': { params: { username: string; password: string }; result: OkResult }
  'account.delete': { params: { username: string }; result: OkResult }

  'desktop.dataDir': { params: undefined; result: DataDirState }
  'desktop.dataDir.set': { params: { dataDir: string }; result: DataDirState }
  'desktop.openUrl': { params: { url: string }; result: OkResult }
}

export type MethodName = keyof MethodMap
export type MethodParams<M extends MethodName> = MethodMap[M]['params']
export type MethodResult<M extends MethodName> = MethodMap[M]['result']

/** 无参数方法允许省略 params；有参数方法必须传，避免漏字段 */
export type RequestArgs<M extends MethodName> =
  undefined extends MethodParams<M> ? [params?: MethodParams<M>] : [params: MethodParams<M>]

/** 渲染层消费的 host 接口：运行时就是 preload 注入的 window.host，只是把方法名收紧了 */
export interface HostClient {
  request<M extends MethodName>(method: M, ...args: RequestArgs<M>): Promise<MethodResult<M>>
  onEvent(cb: (method: string, params: unknown) => void): () => void
}
