import { useCallback } from 'react'
import {
  PageBody,
  PageHead,
  navigate,
  serviceModeLabel,
  serviceStateLabel,
  useToast,
} from '../../app'
import type { HostError } from '../../app'
import {
  AlertTriangleIcon,
  Button,
  Card,
  CardFooter,
  CardHeader,
  EmptyState,
  LogPane,
  PlusIcon,
  PowerIcon,
  RefreshIcon,
  Toast,
  Toggle,
  WarningBanner,
} from '../../ui'
import { servicePageUrl } from './url'
import { useLogHeight } from './useLogHeight'
import { useServiceActions } from './useServiceActions'
import { useServiceLogs } from './useServiceLogs'
import styles from './service.module.css'

/** Toast 不阻塞操作，4 秒后自行消失（组件本身不带定时器） */
const TOAST_MS = 4000

export function ServicePage() {
  const { toast, showToast } = useToast(TOAST_MS)
  const logs = useServiceLogs()
  const { logAreaRef, logHeight } = useLogHeight()
  const notifyFailure = useCallback(
    (failure: HostError) => {
      showToast('error', `操作失败：${failure.message}`)
    },
    [showToast]
  )
  const {
    status,
    busy,
    starting,
    autoOpen,
    setAutoOpen,
    readError,
    displayStatus,
    service,
    baseState,
    running,
    stopped,
    ready,
    setupRequired,
    run,
    retryStatus,
    retryLogs,
    openPage,
  } = useServiceActions({ notifyFailure, reloadLogs: logs.reload })

  // 主操作只看 TCP 探测结果：没装 systemd 时后端会自动起本地进程，安装不再是前置条件。
  const mode = service?.mode
  // 「管理方式」说清当前是谁在托管；none 只有 stopped 才等于「未运行」，
  // running + none 说明服务不由桌面端或 systemd 托管，保持占位不做断言。
  const modeLabel = serviceModeLabel(mode, baseState)
  const statusLabel = starting
    ? '启动中'
    : serviceStateLabel(baseState, { loading: status.loading, error: readError !== null })

  /** 错误时不拿旧 data 填充右侧元信息，避免看起来像刚刚探测过 */
  const meta = readError === null ? displayStatus : null
  const pageUrl = servicePageUrl(service?.listen)
  const actionDisabled = busy !== null || starting || !ready

  // 首次使用没有 Owner 时启动必然失败，主操作换成「新建用户」；
  // 其余情况只看 TCP 探测：running 给重启/停止，stopped 给启动。
  // 没有 systemd（supported=false）也不禁用，后端会自动走本地进程模式。
  const headActions = setupRequired ? (
    <Button
      tone="primary"
      icon={<PlusIcon size={15} />}
      onClick={() => {
        navigate('accounts')
      }}
    >
      新建用户
    </Button>
  ) : running ? (
    <>
      <Button
        tone="secondary"
        icon={<RefreshIcon size={15} />}
        disabled={actionDisabled}
        onClick={() => {
          void run('restart')
        }}
      >
        {starting ? '启动中…' : busy === 'restart' ? '重启中…' : '重启'}
      </Button>
      <Button
        tone="danger"
        icon={<PowerIcon size={15} />}
        disabled={actionDisabled}
        onClick={() => {
          void run('stop')
        }}
      >
        {busy === 'stop' ? '停止中…' : '停止服务'}
      </Button>
    </>
  ) : (
    <Button
      tone="primary"
      icon={<PowerIcon size={15} />}
      disabled={actionDisabled || !stopped}
      onClick={() => {
        void run('start')
      }}
    >
      {starting || busy === 'start' ? '启动中…' : '启动服务'}
    </Button>
  )

  return (
    <>
      <PageHead title="服务" actions={headActions} />
      <PageBody>
        {setupRequired ? (
          <WarningBanner>还没有创建用户，服务需要至少一个所有者账户才能启动。</WarningBanner>
        ) : null}
        <Card className={styles.statusCard}>
          <h2 className="cd-sr-only">服务状态</h2>
          {readError ? (
            <div className={styles.statusError} role="alert">
              <div className={styles.statusLine}>
                <AlertTriangleIcon size={18} className={styles.statusErrorIcon} />
                <span className={styles.statusWord}>无法读取服务状态</span>
              </div>
              <span className={styles.statusErrorText}>
                {readError.code} · {readError.message}
              </span>
              <Button tone="secondary" size="sm" disabled={status.loading} onClick={retryStatus}>
                {status.loading ? '重试中…' : '重试'}
              </Button>
            </div>
          ) : (
            <div className={styles.statusMain} aria-live="polite">
              <div className={styles.statusLine}>
                <span
                  className={`${styles.dot} ${
                    starting ? styles.dotStarting : running ? styles.dotRunning : styles.dotStopped
                  }`}
                  aria-hidden="true"
                />
                <span className={styles.statusWord}>{statusLabel}</span>
              </div>
              <div className={styles.statusActions}>
                <Button
                  tone="secondary"
                  disabled={!running || pageUrl === null}
                  title={
                    running
                      ? pageUrl === null
                        ? '监听地址无法推导出可打开的页面'
                        : undefined
                      : '服务运行后才能打开页面'
                  }
                  onClick={() => {
                    if (pageUrl !== null) {
                      void openPage(pageUrl)
                    }
                  }}
                >
                  打开页面
                </Button>
                {/* 手动打开不受开关影响；开关只决定点「启动服务」成功后是否自动打开 */}
                <div className={styles.autoOpen}>
                  <Toggle checked={autoOpen} onChange={setAutoOpen} label="启动后打开页面" />
                  <span className={styles.autoOpenLabel}>启动后打开页面</span>
                </div>
              </div>
            </div>
          )}
          <dl className={styles.meta}>
            <div className={styles.metaRow}>
              <dt className={styles.metaLabel}>管理方式</dt>
              <dd className={styles.metaValue}>{modeLabel}</dd>
            </div>
            <div className={styles.metaRow}>
              <dt className={styles.metaLabel}>监听地址</dt>
              <dd className={`${styles.metaValue} ${styles.mono}`}>
                {meta?.service.listen ?? '—'}
              </dd>
            </div>
            <div className={styles.metaRow}>
              <dt className={styles.metaLabel}>版本</dt>
              <dd className={`${styles.metaValue} ${styles.mono}`}>{meta?.version ?? '—'}</dd>
            </div>
            <div className={styles.metaRow}>
              <dt className={styles.metaLabel}>数据目录</dt>
              <dd className={`${styles.metaValue} ${styles.mono}`} title={meta?.dataDir}>
                {meta?.dataDir ?? '—'}
              </dd>
            </div>
          </dl>
        </Card>
        <div ref={logAreaRef} className={styles.logArea}>
          {logs.error ? (
            <Card clip>
              <CardHeader title="最近日志" />
              <div className={styles.errorBody} style={{ height: logHeight }}>
                <EmptyState
                  icon={<AlertTriangleIcon size={20} />}
                  title="日志读取失败"
                  description={`${logs.error.code} · ${logs.error.message}`}
                  action={
                    <Button tone="secondary" size="sm" disabled={logs.loading} onClick={retryLogs}>
                      {logs.loading ? '重试中…' : '重试'}
                    </Button>
                  }
                />
              </div>
              <CardFooter>日志不可用</CardFooter>
            </Card>
          ) : (
            <LogPane
              title="最近日志"
              lines={logs.lines}
              count={logs.lines.length}
              height={logHeight}
              emptyText={logs.loading && !logs.loaded ? '正在读取日志…' : '暂无日志'}
              onClear={logs.clear}
              // 快照已是全部（后端上限）、正在读取或没有日志来源时收起收口链接。
              // 停止也不再阻塞：本地模式的日志缓冲在停止后仍然保留，可以翻历史。
              footerAction={
                logs.fullLogs || logs.loading || logs.noLogSource
                  ? undefined
                  : { label: '查看全部日志', onClick: logs.showFullLogs }
              }
            />
          )}
        </div>
        {toast ? (
          <Toast tone={toast.tone} className={styles.toast}>
            {toast.message}
          </Toast>
        ) : null}
      </PageBody>
    </>
  )
}
