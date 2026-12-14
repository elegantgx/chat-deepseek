import type { ThemeChoice } from '../../app'
import { Card, Segmented } from '../../ui'
import type { SegmentedOption } from '../../ui'
import styles from './settings.module.css'

const THEME_OPTIONS: ReadonlyArray<SegmentedOption<ThemeChoice>> = [
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' },
  { value: 'system', label: '跟随系统' },
]

interface AppearanceCardProps {
  theme: ThemeChoice
  onChange: (choice: ThemeChoice) => void
}

export function AppearanceCard({ theme, onChange }: AppearanceCardProps) {
  return (
    <Card>
      <div className={`${styles.settingRow} ${styles.themeRow}`}>
        <span className={styles.settingLabel}>主题</span>
        <div className={`${styles.settingControl} ${styles.stacked}`}>
          <Segmented
            options={THEME_OPTIONS}
            value={theme}
            onChange={onChange}
            label="主题"
            width={260}
          />
          <span className={styles.note}>跟随系统时，随操作系统切换浅色 / 深色。</span>
        </div>
      </div>
    </Card>
  )
}
