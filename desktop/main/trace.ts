/* oxlint-disable no-console */
/** 排障用：CHAT_DEEPSEEK_DEBUG=1 时把生命周期事件打到 stderr */
const debugLifecycle = process.env.CHAT_DEEPSEEK_DEBUG === '1'

export function trace(...args: unknown[]): void {
  if (debugLifecycle) {
    console.warn('[lifecycle]', ...args)
  }
}
