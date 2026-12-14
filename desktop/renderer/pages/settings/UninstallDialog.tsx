import { Button, Dialog } from '../../ui'
import styles from './settings.module.css'

interface UninstallDialogProps {
  open: boolean
  busy: boolean
  onClose: () => void
  onConfirm: () => Promise<void>
}

export function UninstallDialog({ open, busy, onClose, onConfirm }: UninstallDialogProps) {
  return (
    <Dialog
      open={open}
      title="卸载服务？"
      description="将停止服务并删除 systemd 用户单元，已有配置与数据不会被删除。"
      onClose={busy ? undefined : onClose}
      actions={
        <>
          <Button tone="secondary" onClick={onClose} disabled={busy}>
            取消
          </Button>
          <Button
            tone="dangerSolid"
            onClick={() => {
              void onConfirm()
            }}
            disabled={busy}
          >
            {busy ? '卸载中…' : '卸载服务'}
          </Button>
        </>
      }
    >
      <p className={styles.dialogNote}>卸载后可通过「安装为系统服务」重新安装。</p>
    </Dialog>
  )
}
