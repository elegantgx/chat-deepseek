import { useEffect, useRef, useState } from 'react'
import { normalizeHostError, useHost, useRequest } from '../../app'
import type { AccountRow, AuthState } from '../../../contract'
import type { ToastTone } from '../../ui'
import type { AddAccountValues } from './AccountDialogs'
import { GROUP_RANK, canOperate, failureToast, highestRank } from './roles'

export type DialogState =
  | { kind: 'add' }
  | { kind: 'password'; accountId: string }
  | { kind: 'delete'; accountId: string }

interface UseAccountsOptions {
  auth: AuthState
  sessionBusy: boolean
  onSessionLost: () => void
  showToast: (tone: ToastTone, text: string) => void
}

export function useAccounts({ auth, sessionBusy, onSessionLost, showToast }: UseAccountsOptions) {
  const host = useHost()
  const list = useRequest('account.list')
  const [dialog, setDialog] = useState<DialogState | null>(null)
  const [busy, setBusy] = useState(false)
  // 用 ref 卡住重复提交：双击时 state 还没刷新，光看 busy 不够
  const busyRef = useRef(false)

  const accounts = list.data?.accounts ?? []
  const operatorRank = highestRank(auth.groups)
  const canAssignAdmin = operatorRank >= GROUP_RANK.Owner
  const frozen = busy || sessionBusy

  // 列表读到未登录说明会话在中途失效，回上层重新走 whoami，而不是留在空表
  useEffect(() => {
    if (list.error?.code === 'unauthenticated') {
      onSessionLost()
    }
  }, [list.error, onSessionLost])

  const beginOperation = (): boolean => {
    if (busyRef.current) {
      return false
    }
    busyRef.current = true
    setBusy(true)
    return true
  }

  const endOperation = () => {
    busyRef.current = false
    setBusy(false)
  }

  const closeDialog = () => {
    if (!busyRef.current) {
      setDialog(null)
    }
  }

  const openAdd = () => {
    if (!busyRef.current) {
      setDialog({ kind: 'add' })
    }
  }

  const openPassword = (account: AccountRow) => {
    if (!busyRef.current && canOperate(operatorRank, account)) {
      setDialog({ kind: 'password', accountId: account.id })
    }
  }

  const openDelete = (account: AccountRow) => {
    if (!busyRef.current && canOperate(operatorRank, account) && !account.self) {
      setDialog({ kind: 'delete', accountId: account.id })
    }
  }

  const add = async (values: AddAccountValues) => {
    if (!beginOperation()) {
      return
    }
    try {
      // 契约：省略 groups 时后端默认 ["User"]，Admin 只有不传 groups 才能创建普通成员；
      // 显式传任何非空 groups 都需要 Owner，所以成员角色不能传 ['User']。
      await host.request('account.add', {
        username: values.username,
        password: values.password,
        ...(values.role === 'Admin' ? { groups: ['User', 'Admin'] } : {}),
      })
      setDialog(null)
      showToast('success', `已添加用户 ${values.username}`)
      list.reload()
    } catch (failure) {
      const error = normalizeHostError(failure)
      showToast('error', failureToast('add', error))
      if (error.code === 'unauthenticated') {
        onSessionLost()
      }
    } finally {
      endOperation()
    }
  }

  const changePassword = async (password: string) => {
    const target =
      dialog?.kind === 'password' ? accounts.find((a) => a.id === dialog.accountId) : null
    // 对话框已经校验过；页面侧再守一次，避免无效密码被当成成功
    if (!target || !beginOperation()) {
      return
    }
    try {
      await host.request('account.password', { username: target.username, password })
      setDialog(null)
      showToast('success', `已更新 ${target.username} 的密码`)
      if (target.self) {
        // 重置自己的密码会吊销当前会话，直接回登录态重新确认
        onSessionLost()
      } else {
        list.reload()
      }
    } catch (failure) {
      const error = normalizeHostError(failure)
      showToast('error', failureToast('password', error))
      if (error.code === 'unauthenticated') {
        onSessionLost()
      }
    } finally {
      endOperation()
    }
  }

  const remove = async () => {
    const target =
      dialog?.kind === 'delete' ? accounts.find((a) => a.id === dialog.accountId) : null
    if (!target || target.self || !beginOperation()) {
      return
    }
    try {
      await host.request('account.delete', { username: target.username })
      setDialog(null)
      showToast('success', `已删除账户 ${target.username}`)
      list.reload()
    } catch (failure) {
      const error = normalizeHostError(failure)
      showToast('error', failureToast('delete', error))
      if (error.code === 'unauthenticated') {
        onSessionLost()
      }
    } finally {
      endOperation()
    }
  }

  const passwordTarget =
    dialog?.kind === 'password'
      ? (accounts.find((account) => account.id === dialog.accountId) ?? null)
      : null
  const deleteTarget =
    dialog?.kind === 'delete'
      ? (accounts.find((account) => account.id === dialog.accountId) ?? null)
      : null

  return {
    list: {
      accounts,
      loaded: list.data !== null,
      error: list.error,
      loading: list.loading,
      reload: list.reload,
    },
    permissions: {
      canAssignAdmin,
      canOperate: (account: AccountRow) => canOperate(operatorRank, account),
    },
    busy: { operation: busy, frozen },
    dialog: {
      state: dialog,
      passwordTarget,
      deleteTarget,
      openAdd,
      openPassword,
      openDelete,
      close: closeDialog,
    },
    actions: { add, changePassword, remove },
  }
}
