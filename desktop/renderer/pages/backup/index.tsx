import { PageBody, PageHead, formatBytes, formatDateTime, navigate, useToast } from '../../app'
import type { BackupEntry } from '../../../contract'
import {
  AlertTriangleIcon,
  ArchiveIcon,
  Button,
  Card,
  CardFooter,
  Dialog,
  DownloadIcon,
  EmptyState,
  RefreshIcon,
  Table,
  TextButton,
  Toast,
  WarningBanner,
} from '../../ui'
import type { TableColumn } from '../../ui'
import { readFailure } from './errors'
import { useBackups } from './useBackups'
import styles from './backup.module.css'

/**
 * 备份页：`system.status` 决定警告条与禁用，`backup.list` 提供归档列表。
 * 两个请求都拿到结果之前不判断服务状态，避免首帧闪一下错误的状态。
 */
export function BackupPage() {
  const { toast, showToast } = useToast()
  const {
    backups,
    dir,
    ready,
    loading,
    readError,
    canOperate,
    running,
    busy,
    creating,
    restoring,
    deleting,
    restoreTarget,
    deleteTarget,
    create,
    confirmRestore,
    confirmDelete,
    openRestore,
    openDelete,
    closeRestore,
    closeDelete,
    retry,
  } = useBackups(showToast)

  const columns: TableColumn<BackupEntry>[] = [
    {
      key: 'file',
      header: '文件名',
      width: '40%',
      render: (row) => (
        <span className={styles.file} title={row.file}>
          {row.file}
        </span>
      ),
    },
    {
      key: 'time',
      header: '时间',
      width: '20%',
      render: (row) => <span className={styles.time}>{formatDateTime(row.mtime) ?? '—'}</span>,
    },
    {
      key: 'size',
      header: '大小',
      width: '10%',
      render: (row) => <span className={styles.size}>{formatBytes(row.size)}</span>,
    },
  ]

  return (
    <>
      <PageHead
        title="备份"
        actions={
          <Button
            icon={<DownloadIcon size={16} />}
            disabled={!canOperate || running || busy}
            onClick={create}
          >
            {creating ? '正在备份…' : '立即备份'}
          </Button>
        }
      />
      <PageBody>
        {canOperate && running ? (
          <WarningBanner
            action={
              <TextButton
                tone="quiet"
                className={styles.bannerAction}
                onClick={() => {
                  navigate('service')
                }}
              >
                去停止
              </TextButton>
            }
          >
            服务运行中，备份已暂停。请先停止服务。
          </WarningBanner>
        ) : null}

        <Card grow clip>
          {readError && !loading ? (
            <div className={styles.empty}>
              <EmptyState
                title="无法读取备份数据"
                description={readFailure(readError)}
                icon={<AlertTriangleIcon />}
                action={
                  <Button tone="secondary" icon={<RefreshIcon size={16} />} onClick={retry}>
                    重试
                  </Button>
                }
              />
            </div>
          ) : !ready ? (
            <div className={styles.empty}>
              <EmptyState title="正在读取备份…" icon={<ArchiveIcon />} />
            </div>
          ) : backups.length === 0 ? (
            <div className={styles.empty}>
              <EmptyState
                title="还没有备份"
                description="停止服务后点「立即备份」。"
                icon={<ArchiveIcon />}
              />
            </div>
          ) : (
            <div className={styles.tableScroll}>
              <Table<BackupEntry>
                columns={columns}
                rows={backups}
                rowKey={(row) => row.file}
                caption="备份列表"
                actions={{
                  width: '30%',
                  render: (row) => (
                    <>
                      <TextButton
                        tone="accent"
                        disabled={running || busy}
                        onClick={() => {
                          openRestore(row)
                        }}
                      >
                        恢复
                      </TextButton>
                      <TextButton
                        tone="danger"
                        disabled={busy}
                        onClick={() => {
                          openDelete(row)
                        }}
                      >
                        删除
                      </TextButton>
                    </>
                  ),
                }}
              />
            </div>
          )}
          {canOperate ? (
            <CardFooter
              end={
                <span className={styles.footerDir} title={dir}>
                  {dir}
                </span>
              }
            >
              共 {backups.length} 个备份
            </CardFooter>
          ) : null}
        </Card>
      </PageBody>

      <Dialog
        open={restoreTarget !== null}
        title="恢复这份备份？"
        description={
          restoreTarget
            ? `将用 ${restoreTarget.file} 覆盖 config.json、chat.db、master.key 和 files/，且不可撤销。`
            : undefined
        }
        onClose={busy ? undefined : closeRestore}
        actions={
          <>
            <Button tone="secondary" disabled={busy} onClick={closeRestore}>
              取消
            </Button>
            <Button tone="dangerSolid" disabled={busy} onClick={confirmRestore}>
              {restoring ? '正在恢复…' : '恢复'}
            </Button>
          </>
        }
      />

      <Dialog
        open={deleteTarget !== null}
        title="删除这份备份？"
        description={deleteTarget ? `${deleteTarget.file} 将被永久删除，无法恢复。` : undefined}
        onClose={busy ? undefined : closeDelete}
        actions={
          <>
            <Button tone="secondary" disabled={busy} onClick={closeDelete}>
              取消
            </Button>
            <Button tone="dangerSolid" disabled={busy} onClick={confirmDelete}>
              {deleting ? '正在删除…' : '删除'}
            </Button>
          </>
        }
      />

      <Dialog
        open={creating === true}
        title="正在创建备份"
        description="正在打包数据目录，请稍候。"
      />

      {toast ? (
        <Toast tone={toast.tone} className={styles.toast}>
          {toast.message}
        </Toast>
      ) : null}
    </>
  )
}
