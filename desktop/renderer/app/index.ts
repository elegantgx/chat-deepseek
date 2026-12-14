/**
 * 页面用的 app 入口：外壳里的页面只从这里拿共享能力。
 * 路由 / Provider 这类只在 App 内部用，不从这里透出（ServiceStatusProvider 除外）。
 */
export { PageBody, PageHead } from './frame'
export { formatBytes, formatDateTime } from './format'
export { normalizeHostError } from './host/errors'
export type { HostError } from './host/errors'
export { useHost } from './host/context'
export { useHostEvent, useRequest } from './host/useRequest'
export { ServiceStatusProvider, useServiceStatus } from './status/context'
export { serviceModeLabel, serviceStateLabel } from './status/labels'
export { navigate } from './location'
export { useTheme } from './theme'
export type { ThemeChoice } from './theme'
export { useToast } from './useToast'
