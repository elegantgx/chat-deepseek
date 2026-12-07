/**
 * 页面用的 app 入口：外壳里的页面只从这里拿共享能力。
 * 路由 / 主题 Provider 这类只在 App 内部用，不从这里透出。
 */
export { PageBody, PageHead } from './frame'
export { formatBytes, formatDateTime } from './format'
export { normalizeHostError, useHost, useHostEvent, useRequest, useSystemStatus } from './host'
export type { HostError } from './host'
export { navigate } from './location'
export { useTheme } from './theme'
export type { ThemeChoice } from './theme'
export { useToast } from './useToast'
