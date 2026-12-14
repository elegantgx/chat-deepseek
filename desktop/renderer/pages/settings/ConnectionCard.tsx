import { Button, Card, Field, Segmented } from '../../ui'
import type { SegmentedOption } from '../../ui'
import type { DataDirGroup } from './useDataDir'
import type { SettingsFormGroup } from './useSettingsForm'
import { CONFIG_FIELDS } from './config-fields'
import styles from './settings.module.css'

/** 连接方式只是本地选择：SSH 未实现，选中它只提示并保持 local，不写 config。 */
export type ConnectionMode = 'local' | 'ssh'

const CONNECTION_OPTIONS: ReadonlyArray<SegmentedOption<ConnectionMode>> = [
  { value: 'local', label: '本地' },
  { value: 'ssh', label: 'SSH' },
]

interface ConnectionCardProps {
  form: SettingsFormGroup
  dataDir: DataDirGroup
  formDisabled: boolean
  dataDirDisabled: boolean
  onConnectionMode: (mode: ConnectionMode) => void
}

export function ConnectionCard({
  form,
  dataDir,
  formDisabled,
  dataDirDisabled,
  onConnectionMode,
}: ConnectionCardProps) {
  return (
    <Card>
      {form.configError === null ? null : (
        <div className={styles.loadError} role="alert">
          <span className={styles.loadErrorText}>读取配置失败：{form.configError.message}</span>
          <Button
            size="sm"
            tone="secondary"
            onClick={form.reloadConfig}
            disabled={form.configLoading}
          >
            {form.configLoading ? '重试中…' : '重试'}
          </Button>
        </div>
      )}
      <div className={`${styles.settingRow} ${styles.themeRow}`}>
        <span className={styles.settingLabel}>连接方式</span>
        <div className={`${styles.settingControl} ${styles.stacked}`}>
          <Segmented
            options={CONNECTION_OPTIONS}
            value="local"
            onChange={onConnectionMode}
            label="连接方式"
            width={260}
          />
          <span className={styles.note}>SSH 连接方式暂未实现，当前只支持本机回环。</span>
        </div>
      </div>
      {CONFIG_FIELDS.map((field) => (
        <Field
          key={field.key}
          className={styles.fieldRow}
          label={field.label}
          value={form.draft[field.key]}
          onChange={(value) => form.updateField(field.key, value)}
          disabled={formDisabled}
          error={form.errors[field.key]}
          placeholder={form.ready ? field.placeholder : form.placeholder}
          mono
        />
      ))}
      <Field
        className={styles.fieldRow}
        label="数据目录"
        value={dataDir.draft}
        onChange={dataDir.update}
        disabled={dataDirDisabled}
        error={dataDir.fieldError}
        placeholder={dataDir.placeholder}
        mono
      />
      {dataDir.info === null && dataDir.readError !== null ? (
        <div className={styles.dataDirLoadError} role="alert">
          <span className={styles.dataDirErrorText}>
            读取数据目录失败：{dataDir.readError.message}
          </span>
          <Button size="sm" tone="secondary" onClick={dataDir.reload} disabled={dataDir.loading}>
            {dataDir.loading ? '重试中…' : '重试'}
          </Button>
        </div>
      ) : (
        <div className={styles.dataDirNotes}>
          {dataDir.restartRequired ? (
            <p className={`${styles.dataDirNote} ${styles.dataDirWarn}`}>已保存，重启应用后生效</p>
          ) : null}
          <p className={styles.dataDirNote}>
            {dataDir.envOverride === null
              ? '保存后不会立即切换；重启应用后才使用新目录。'
              : '当前由环境变量 CHAT_DEEPSEEK_DATA_DIR 指定，界面不能修改'}
          </p>
        </div>
      )}
    </Card>
  )
}
