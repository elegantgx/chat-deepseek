import type { ServiceMode, ServiceState } from '../../../contract'

const STATE_LABEL: Record<ServiceState, string> = {
  running: '运行中',
  stopped: '已停止',
  starting: '启动中',
  unknown: '状态未知',
}

/**
 * 服务状态文案：读失败优先于旧数据，加载中不与「状态未知」混为一谈。
 * 设置页、服务页、侧栏底部共用这一份，避免同一种状态出现两种说法。
 */
export function serviceStateLabel(
  state: ServiceState | undefined,
  options: { loading: boolean; error: boolean }
): string {
  if (options.error) {
    return '无法读取服务状态'
  }
  if (state !== undefined && state !== 'unknown') {
    return STATE_LABEL[state]
  }
  return options.loading ? '读取中…' : '状态未知'
}

/** `state` 与 `mode` 正交：mode 回答「谁在托管」，none 只有停止时才等于「未运行」 */
export function serviceModeLabel(
  mode: ServiceMode | undefined,
  state: ServiceState | undefined
): string {
  if (mode === 'systemd') {
    return 'systemd 用户单元'
  }
  if (mode === 'process') {
    return '桌面端本地进程'
  }
  if (mode === 'none') {
    return state === 'stopped' ? '未运行' : '—'
  }
  return '—'
}
