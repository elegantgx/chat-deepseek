import type { ReactNode } from 'react'
import { AlertTriangleIcon } from './icons'
import styles from './WarningBanner.module.css'

interface WarningBannerProps {
  children: ReactNode
  /** 右侧收口操作（如「去停止」）；不传时只有文案 */
  action?: ReactNode
}

/**
 * 页面级警告条：直接铺在纸面上、不进卡片（备份页与服务页首次使用共用同款）。
 */
export function WarningBanner({ children, action }: WarningBannerProps) {
  return (
    <div className={styles.banner}>
      <AlertTriangleIcon size={16} />
      <span className={styles.text}>{children}</span>
      {action}
    </div>
  )
}
