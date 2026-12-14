import { PageBody, PageHead, formatDateTime } from '../../app'
import type { AccountRow, AuthState } from '../../../contract'
import { Badge, Button, Card, CardFooter, PlusIcon, Table, TextButton } from '../../ui'
import type { TableColumn, ToastTone } from '../../ui'
import { AddAccountDialog, ChangePasswordDialog, DeleteAccountDialog } from './AccountDialogs'
import { LoadingCard, ReadErrorCard } from './StateCards'
import { initials, roleLabel } from './roles'
import { useAccounts } from './useAccounts'
import styles from './page.module.css'

const COLUMNS: ReadonlyArray<TableColumn<AccountRow>> = [
  {
    key: 'username',
    header: '用户名',
    width: '26%',
    render: (row) => (
      <span className={styles.cellUser}>
        <span className={styles.avatarSm} aria-hidden="true">
          {initials(row.username)}
        </span>
        {row.username}
      </span>
    ),
  },
  {
    key: 'role',
    header: '角色',
    width: '14%',
    render: (row) => roleLabel(row.groups),
  },
  {
    key: 'createdAt',
    header: '创建时间',
    width: '26%',
    render: (row) => (
      <span className={styles.createdAt}>{formatDateTime(row.createdAt) ?? row.createdAt}</span>
    ),
  },
]

interface AccountsPanelProps {
  auth: AuthState
  sessionBusy: boolean
  onLogout: () => void
  onSessionLost: () => void
  showToast: (tone: ToastTone, text: string) => void
}

/**
 * 已登录后的账户列表。只在 `auth.whoami` 为 true 时挂载，
 * 退出登录时随登录卡切换一起卸载，列表数据自然清空。
 */
export function AccountsPanel({
  auth,
  sessionBusy,
  onLogout,
  onSessionLost,
  showToast,
}: AccountsPanelProps) {
  const { list, permissions, busy, dialog, actions } = useAccounts({
    auth,
    sessionBusy,
    onSessionLost,
    showToast,
  })

  return (
    <>
      <PageHead
        title="账户"
        actions={
          <Button
            tone="primary"
            icon={<PlusIcon />}
            disabled={busy.frozen}
            onClick={dialog.openAdd}
          >
            添加用户
          </Button>
        }
      />
      <PageBody>
        <Card className={styles.currentCard}>
          <span className={styles.avatar} aria-hidden="true">
            {initials(auth.username ?? '')}
          </span>
          <div className={styles.userInfo}>
            <div className={styles.userLine}>
              <span className={styles.userName}>{auth.username ?? '—'}</span>
              <Badge>{roleLabel(auth.groups)}</Badge>
            </div>
            <span className={styles.userSub}>当前登录</span>
          </div>
          <Button
            tone="secondary"
            className={styles.logout}
            disabled={busy.frozen}
            onClick={onLogout}
          >
            退出
          </Button>
        </Card>

        <p className={styles.note}>账户用于登录 Web 端和桌面端</p>

        {list.error ? (
          <ReadErrorCard
            title="无法加载账户列表"
            error={list.error}
            busy={list.loading}
            onRetry={list.reload}
          />
        ) : list.loaded ? (
          <Card grow clip>
            <div className={styles.tableScroll}>
              <Table
                caption="账户列表"
                columns={COLUMNS}
                rows={list.accounts}
                rowKey={(row) => row.id}
                actions={{
                  width: '34%',
                  render: (row) => {
                    const operable = permissions.canOperate(row)
                    return (
                      <>
                        <TextButton
                          tone="accent"
                          aria-label={`修改 ${row.username} 的密码`}
                          disabled={busy.frozen || !operable}
                          onClick={() => dialog.openPassword(row)}
                        >
                          改密码
                        </TextButton>
                        <TextButton
                          tone="danger"
                          aria-label={
                            row.self ? '当前登录账户不能删除' : `删除账户 ${row.username}`
                          }
                          disabled={busy.frozen || !operable || row.self}
                          onClick={() => dialog.openDelete(row)}
                        >
                          删除
                        </TextButton>
                      </>
                    )
                  },
                }}
              />
            </div>
            <CardFooter>共 {list.accounts.length} 个账户</CardFooter>
          </Card>
        ) : (
          <LoadingCard title="正在加载账户…" description="账户列表来自本机 ipc。" />
        )}
      </PageBody>

      <AddAccountDialog
        open={dialog.state?.kind === 'add'}
        busy={busy.operation}
        canAssignAdmin={permissions.canAssignAdmin}
        onClose={dialog.close}
        onSubmit={actions.add}
      />
      <ChangePasswordDialog
        open={dialog.state?.kind === 'password'}
        account={dialog.passwordTarget}
        busy={busy.operation}
        onClose={dialog.close}
        onSubmit={actions.changePassword}
      />
      <DeleteAccountDialog
        open={dialog.state?.kind === 'delete'}
        account={dialog.deleteTarget}
        busy={busy.operation}
        onClose={dialog.close}
        onConfirm={actions.remove}
      />
    </>
  )
}
