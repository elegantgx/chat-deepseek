import type { HostErrorPayload } from '../ipc'

/** 把任意 reject 值收敛成带 code 的失败载荷；ipc 与 local methods 共用 */
export function toHostError(value: unknown): HostErrorPayload {
  if (typeof value === 'object' && value !== null) {
    const record = value as { code?: unknown; message?: unknown }
    const hasCode = typeof record.code === 'string' || typeof record.code === 'number'
    const code = hasCode ? String(record.code) : 'backend_error'
    const message = typeof record.message === 'string' ? record.message : '后端返回了未说明的错误'
    return { code, message }
  }
  if (typeof value === 'string' && value !== '') {
    return { code: 'backend_error', message: value }
  }
  return { code: 'backend_error', message: '后端返回了未说明的错误' }
}
