import type { HostError } from '../../app'

export type OperationKind = 'create' | 'restore' | 'delete'

const FAILURE_PREFIX: Record<OperationKind, string> = {
  create: '备份失败',
  restore: '恢复失败',
  delete: '删除失败',
}

/**
 * 写操作失败按 code 呈现：`unavailable` 的 message 已经是可读原因
 * （如「服务运行中，备份已暂停」），直接用；其它错误带上 code 便于排查。
 * 不解析 message 做逻辑判断。
 */
export function writeFailure(kind: OperationKind, failure: HostError): string {
  if (failure.code === 'unavailable') {
    return failure.message
  }
  return `${FAILURE_PREFIX[kind]}：${failure.code}: ${failure.message}`
}

/** 读失败给一句能行动的说明；`unavailable` 的 message 本身已是原因 */
export function readFailure(failure: HostError): string {
  if (failure.code === 'unavailable') {
    return failure.message
  }
  return `${failure.message}（${failure.code}）`
}
