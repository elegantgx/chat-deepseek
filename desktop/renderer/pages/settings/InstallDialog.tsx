import { Button, Dialog, TextButton, Toggle } from '../../ui'
import type { InstallState, LingerState } from './useServiceUnit'
import styles from './settings.module.css'

interface InstallDialogProps {
  state: InstallState
  linger: LingerState
  dataDir: string | undefined
  listen: string | undefined
  onClose: () => void
}

export function InstallDialog({ state, linger, dataDir, listen, onClose }: InstallDialogProps) {
  return (
    <Dialog
      open={state.open}
      title={state.wasInstalled ? '重新安装系统服务' : '安装系统服务'}
      onClose={state.busy ? undefined : onClose}
      actions={
        <>
          <Button tone="secondary" onClick={onClose} disabled={state.busy}>
            {state.finishedWithWarnings ? '关闭' : '取消'}
          </Button>
          {state.finishedWithWarnings ? null : (
            <Button
              onClick={() => {
                void state.submit()
              }}
              disabled={state.busy}
            >
              {state.primaryLabel}
            </Button>
          )}
        </>
      }
    >
      <div className={styles.installBody}>
        <dl className={styles.installMeta}>
          <div className={styles.installMetaRow}>
            <dt className={styles.installMetaLabel}>数据目录</dt>
            <dd className={styles.installMetaValue}>{dataDir ?? '—'}</dd>
          </div>
          <div className={styles.installMetaRow}>
            <dt className={styles.installMetaLabel}>监听地址</dt>
            <dd className={styles.installMetaValue}>{listen ?? '—'}</dd>
          </div>
        </dl>

        <div className={styles.installOptionRow}>
          <div className={styles.installOptionText}>
            <span className={styles.installOptionLabel}>开机自启</span>
            <span className={styles.installOptionHint}>
              {state.wasInstalled ? '重新安装会按此设置更新' : '安装后开机自动启动服务'}
            </span>
          </div>
          <Toggle
            checked={state.enable}
            onChange={state.setEnable}
            label="开机自启"
            disabled={state.busy || state.finishedWithWarnings}
            className={styles.installToggle}
          />
        </div>

        <div className={styles.installOptionRow}>
          <div className={styles.installOptionText}>
            <span className={styles.installOptionLabel}>{state.startLabel}</span>
            <span className={styles.installOptionHint}>
              {state.wasInstalled && state.wasRunning
                ? '先停止再启动，确保新单元生效'
                : '安装完成后启动服务'}
            </span>
          </div>
          <Toggle
            checked={state.start}
            onChange={state.setStart}
            label={state.startLabel}
            disabled={state.busy || state.finishedWithWarnings}
            className={styles.installToggle}
          />
        </div>

        <div className={styles.lingerBlock}>
          <div className={styles.lingerHead}>
            <span className={styles.installOptionLabel}>linger</span>
            <span className={linger.enabled ? styles.lingerOn : styles.lingerOff}>
              {linger.enabled ? '已开启（注销后服务继续运行）' : '未开启（注销后服务会停止）'}
            </span>
          </div>
          <div className={styles.lingerCommandRow}>
            <input
              className={styles.lingerCommand}
              value={linger.command}
              readOnly
              aria-label="linger 命令"
            />
            <TextButton
              tone="quiet"
              onClick={() => {
                void linger.copy()
              }}
              disabled={state.busy}
            >
              {linger.copied ? '已复制' : '复制'}
            </TextButton>
          </div>
        </div>

        {state.error === null ? null : (
          <p className={styles.installError} role="alert">
            {state.error}
          </p>
        )}

        {state.warnings.length === 0 ? null : (
          <div className={styles.installWarnings} role="status">
            <p className={styles.installWarningsTitle}>
              {state.wasInstalled ? '更新完成，但需要留意' : '安装完成，但需要留意'}
            </p>
            <ul className={styles.installWarningList}>
              {state.warnings.map((warning, index) => (
                <li key={`${index}-${warning}`}>{warning}</li>
              ))}
            </ul>
          </div>
        )}
      </div>
    </Dialog>
  )
}
