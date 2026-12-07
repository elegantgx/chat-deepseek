/**
 * 桌面端设计系统入口：组件 + token + 全局基线。
 * 页面从 '../ui' 引入即可同时拿到 --* 变量与 reset，不需要再单独引 CSS。
 */
import './tokens.css'
import './global.css'

export { Badge } from './Badge'

/* 品牌标是文件资产（renderer/assets/brand.svg），不是内联图标 */
export { BrandMark } from './BrandMark'

export { Button } from './Button'

export { Card, CardFooter, CardHeader } from './Card'

export { Dialog } from './Dialog'

export { EmptyState } from './EmptyState'

export { Field } from './Field'

export { LogPane } from './LogPane'
export type { LogLevel, LogLine } from './LogPane'

export { Paper } from './Paper'

export { Segmented } from './Segmented'
export type { SegmentedOption } from './Segmented'

export { Sidebar, SidebarBrand, SidebarItem } from './Sidebar'

export { StatusPill } from './StatusPill'
export type { StatusKind } from './StatusPill'

export { Table } from './Table'
export type { TableColumn } from './Table'

export { TextButton } from './TextButton'

export { Toast } from './Toast'
export type { ToastTone } from './Toast'

export { Toggle } from './Toggle'

export { WarningBanner } from './WarningBanner'

/* 图标随设计系统一起发：24 网格 / 1.5 描边 / round cap */
export {
  AlertTriangleIcon,
  ArchiveIcon,
  DatabaseIcon,
  DownloadIcon,
  PlusIcon,
  PowerIcon,
  RefreshIcon,
  ServerIcon,
  SlidersIcon,
  UsersIcon,
} from './icons'
export type { IconProps } from './icons'
