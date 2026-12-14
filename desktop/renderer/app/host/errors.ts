import type { HostErrorPayload } from '../../../ipc'

/**
 * 页面消费的失败值：与 preload / 主进程的契约同一个形状。
 * preload 抛的是纯对象（Error 跨 contextBridge 会丢 code），这里只做一次归一化。
 */
export type HostError = HostErrorPayload

export function normalizeHostError(value: unknown): HostError {
  if (typeof value === 'object' && value !== null && 'code' in value && 'message' in value) {
    const { code, message } = value as { code: unknown; message: unknown }
    return { code: String(code), message: String(message) }
  }
  if (value instanceof Error) {
    return { code: 'internal', message: value.message }
  }
  return { code: 'internal', message: '未知错误' }
}
