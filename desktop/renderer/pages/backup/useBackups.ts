import { useRef, useState } from 'react'
import { normalizeHostError, useHost, useRequest, useServiceStatus } from '../../app'
import type { BackupEntry } from '../../../contract'
import type { ToastTone } from '../../ui'
import { writeFailure } from './errors'
import type { OperationKind } from './errors'

/**
 * 备份页的读写状态：列表、写操作串行、目标对话框，以及恢复后列表与服务状态同时失效。
 * Toast 留在页面：创建、恢复、删除和页面其他提示共用同一个实例，这里只接收失败上报。
 */
export function useBackups(showToast: (tone: ToastTone, message: string) => void) {
  const host = useHost()
  const status = useServiceStatus()
  const list = useRequest('backup.list')

  const [operation, setOperation] = useState<OperationKind | null>(null)
  const [restoreTarget, setRestoreTarget] = useState<BackupEntry | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<BackupEntry | null>(null)

  /** 同步守卫：state 要等下一次渲染，双击时只靠 state 仍可能排进第二个写操作 */
  const inFlight = useRef(false)

  const backups = list.data?.backups ?? []
  const ready = status.data !== null && list.data !== null
  const loading = status.loading || list.loading
  const readError = status.error ?? list.error
  const canOperate = ready && readError === null
  const running = status.data?.service.state === 'running'
  const busy = operation !== null
  const creating = operation === 'create'
  const restoring = operation === 'restore'
  const deleting = operation === 'delete'

  const begin = (next: OperationKind): boolean => {
    if (inFlight.current) {
      return false
    }
    inFlight.current = true
    setOperation(next)
    return true
  }

  const settle = () => {
    inFlight.current = false
    setOperation(null)
  }

  const create = async () => {
    if (!canOperate || running || !begin('create')) {
      return
    }
    try {
      const created = await host.request('backup.create')
      showToast('success', `备份已写入 ${created.file}`)
      list.reload()
    } catch (failure: unknown) {
      showToast('error', writeFailure('create', normalizeHostError(failure)))
    } finally {
      settle()
    }
  }

  const confirmRestore = async () => {
    const target = restoreTarget
    if (!target || running || !begin('restore')) {
      return
    }
    try {
      const result = await host.request('backup.restore', {
        file: target.file,
      })
      showToast('success', `已恢复 ${result.restored.length} 项`)
      // 恢复会覆盖 config.json/chat.db，列表目录和服务监听都可能变，两个读请求都要重拉
      list.reload()
      status.reload()
    } catch (failure: unknown) {
      showToast('error', writeFailure('restore', normalizeHostError(failure)))
    } finally {
      setRestoreTarget(null)
      settle()
    }
  }

  const confirmDelete = async () => {
    const target = deleteTarget
    if (!target || !begin('delete')) {
      return
    }
    try {
      await host.request('backup.delete', { file: target.file })
      showToast('success', `已删除 ${target.file}`)
      list.reload()
    } catch (failure: unknown) {
      showToast('error', writeFailure('delete', normalizeHostError(failure)))
    } finally {
      setDeleteTarget(null)
      settle()
    }
  }

  const openRestore = (entry: BackupEntry) => {
    if (!running && !inFlight.current) {
      setRestoreTarget(entry)
    }
  }

  const openDelete = (entry: BackupEntry) => {
    if (!inFlight.current) {
      setDeleteTarget(entry)
    }
  }

  const closeRestore = () => {
    if (!inFlight.current) {
      setRestoreTarget(null)
    }
  }

  const closeDelete = () => {
    if (!inFlight.current) {
      setDeleteTarget(null)
    }
  }

  const retry = () => {
    status.reload()
    list.reload()
  }

  return {
    backups,
    dir: list.data?.dir,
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
  }
}
