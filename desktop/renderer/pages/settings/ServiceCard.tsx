import { Button, Card, StatusPill } from '../../ui'
import type { ServiceViewGroup } from './useServiceUnit'
import styles from './settings.module.css'

interface ServiceCardProps {
  view: ServiceViewGroup
  busy: boolean
  onInstall: () => void
  onUninstall: () => void
}

export function ServiceCard({ view, busy, onInstall, onUninstall }: ServiceCardProps) {
  return (
    <Card>
      <div className={styles.settingRow}>
        <span className={styles.settingLabel}>服务状态</span>
        <div className={styles.settingControl}>
          <StatusPill status={view.status} label={view.statusLabel} />
        </div>
      </div>
      <div className={styles.settingRow}>
        <span className={styles.settingLabel}>管理方式</span>
        <span className={styles.modeValue}>
          {view.modeLabel}
          {view.modeHint === '' ? null : (
            <span className={view.modeWarn ? styles.modeWarn : styles.modeHint}>
              {' · '}
              {view.modeHint}
            </span>
          )}
        </span>
        <div className={styles.serviceActions}>
          <Button
            tone="secondary"
            onClick={onInstall}
            disabled={busy || !view.supported || !view.ready}
            title={view.supported ? undefined : '当前平台没有 systemd，无法安装为系统服务'}
          >
            {view.installLabel}
          </Button>
          {view.ready && view.installed ? (
            <Button tone="danger" onClick={onUninstall} disabled={busy}>
              {view.uninstallBusy ? '卸载中…' : '卸载服务'}
            </Button>
          ) : null}
        </div>
      </div>
    </Card>
  )
}
