import { PageBody, PageHead, useToast } from '../../app'
import { Toast } from '../../ui'
import { AccountsPanel } from './AccountsPanel'
import { LoginCard } from './LoginCard'
import { SetupCard } from './SetupCard'
import { LoadingCard, ReadErrorCard } from './StateCards'
import { useSession } from './useSession'
import styles from './page.module.css'

export function AccountsPage() {
  const { toast, showToast } = useToast()
  const { whoami, busy, sessionLost, actions } = useSession({ showToast })

  const toastNode = toast ? (
    <Toast tone={toast.tone} className={styles.toast}>
      {toast.message}
    </Toast>
  ) : null

  if (whoami.error) {
    return (
      <>
        <PageHead title="账户" />
        <PageBody>
          <ReadErrorCard
            title="无法读取登录状态"
            error={whoami.error}
            busy={whoami.loading}
            onRetry={whoami.reload}
          />
        </PageBody>
        {toastNode}
      </>
    )
  }

  if (!whoami.data) {
    return (
      <>
        <PageHead title="账户" />
        <PageBody>
          <LoadingCard title="正在读取登录状态…" description="登录态由本机 ipc 提供。" />
        </PageBody>
        {toastNode}
      </>
    )
  }

  if (whoami.data.authenticated) {
    return (
      <>
        <AccountsPanel
          auth={whoami.data}
          sessionBusy={busy}
          onLogout={actions.logout}
          onSessionLost={sessionLost}
          showToast={showToast}
        />
        {toastNode}
      </>
    )
  }

  if (!whoami.data.initialized) {
    return (
      <>
        <PageHead title="账户" />
        <PageBody>
          <SetupCard busy={busy} onSetup={actions.setup} />
        </PageBody>
        {toastNode}
      </>
    )
  }

  return (
    <>
      <PageHead title="账户" />
      <PageBody>
        <LoginCard busy={busy} onLogin={actions.login} />
      </PageBody>
      {toastNode}
    </>
  )
}
