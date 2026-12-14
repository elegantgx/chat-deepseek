import { Card } from '../../ui'
import styles from './settings.module.css'

interface AboutCardProps {
  version: string | undefined
}

export function AboutCard({ version }: AboutCardProps) {
  return (
    <Card>
      <div className={styles.settingRow}>
        <span className={styles.settingLabel}>版本</span>
        <span className={styles.monoValue}>{version ?? '—'}</span>
      </div>
    </Card>
  )
}
