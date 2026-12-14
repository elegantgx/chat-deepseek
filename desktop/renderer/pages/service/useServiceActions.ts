import { useCallback, useEffect, useRef, useState } from 'react'
import { normalizeHostError, useHost, useRequest, useServiceStatus } from '../../app'
import type { HostError } from '../../app'
import type { SystemStatus } from '../../../contract'
import { servicePageUrl } from './url'

type ServiceAction = 'start' | 'stop' | 'restart'

/** 启动返回 starting 后，TCP 探测没通过是常态；按契约轮询到 running/stopped */
const START_POLL_MS = 700
const START_POLL_TIMEOUT_MS = 20_000

interface ServiceActionsOptions {
  /** Toast 留在页面：这里只上报失败，不决定呈现方式 */
  notifyFailure: (failure: HostError) => void
  /** 状态变化后日志快照要跟着重拉 */
  reloadLogs: () => void
}

/**
 * 服务页的写操作与状态机：start/stop/restart 之后的状态收敛、starting 轮询，
 * 以及「启动成功后自动打开页面」的一次性意图。
 * 状态读取统一走 useServiceStatus，轮询只是把结果落到 liveStatus，不另起一份共享状态。
 */
export function useServiceActions({ notifyFailure, reloadLogs }: ServiceActionsOptions) {
  const host = useHost()
  const status = useServiceStatus()
  const { reload: reloadStatus } = status

  // 首次使用（数据目录里没有活动 Owner）时 serve 必然起不来：
  // 页面先给创建入口，不让用户点一次启动再看日志里的 CLI 报错。
  const auth = useRequest('auth.whoami')
  const needsSetup = auth.data?.initialized === false

  /** starting 是本地进行中态：契约里 system.status 只给 running/stopped/unknown */
  const [starting, setStarting] = useState(false)
  /** 轮询拿到的最新快照；在 hook 的 reload 完成前顶替旧 data */
  const [liveStatus, setLiveStatus] = useState<SystemStatus | null>(null)
  /** 轮询自己的 system.status 失败，和 hook 的读取错误走同一个错误分支 */
  const [pollError, setPollError] = useState<HostError | null>(null)
  const [busy, setBusy] = useState<ServiceAction | null>(null)
  /** 启动后是否自动打开页面：组件内存状态，刷新页面回到默认开 */
  const [autoOpen, setAutoOpen] = useState(true)
  /** 只有用户点「启动服务」成功后才置位；页面加载时已在运行不会触发 */
  const autoOpenPendingRef = useRef(false)
  const pollTimerRef = useRef<number | null>(null)
  const awaitingReloadRef = useRef(false)
  const sawReloadLoadingRef = useRef(false)

  // 错误态优先于旧 data：useRequest 失败时会保留旧 data，不能拿它冒充当前状态。
  const readError = pollError ?? status.error
  const displayStatus = liveStatus ?? status.data
  // 读失败时不要把旧 data 的状态拿来做按钮/文案判断。
  const service = readError === null ? displayStatus?.service : undefined
  const baseState = service?.state
  const running = baseState === 'running'
  const stopped = baseState === 'stopped'
  const ready = !starting && !status.loading && readError === null && displayStatus !== null
  // 没有活动 Owner 且服务没在运行时，启动必然失败：主操作换成「新建用户」。
  // 服务仍在跑（例如由 systemd 独立管理）时保留重启/停止，不抢走操作。
  const setupRequired = needsSetup && !running

  // service.start/restart 返回 starting 时后端只保证进程/单元已拉起，端口未必就绪；
  // 轮询到 TCP 探测出 running/stopped 为止（本地模式与 systemd 走同一条路径）。
  useEffect(() => {
    if (!starting) {
      return
    }
    let cancelled = false
    const startedAt = Date.now()

    const finish = () => {
      if (cancelled) {
        return
      }
      setStarting(false)
      // 等 useRequest 完成这次 reload 再释放 liveStatus，避免闪回旧状态
      awaitingReloadRef.current = true
      sawReloadLoadingRef.current = false
      reloadStatus()
    }

    const tick = async () => {
      try {
        const next = await host.request('system.status')
        if (cancelled) {
          return
        }
        setLiveStatus(next)
        if (next.service.state === 'running' || next.service.state === 'stopped') {
          // 停在 stopped 或超时都没有可打开的页面，清掉这次自动打开意图
          if (next.service.state === 'stopped') {
            autoOpenPendingRef.current = false
          }
          finish()
          reloadLogs()
          return
        }
        if (Date.now() - startedAt >= START_POLL_TIMEOUT_MS) {
          // 超时也退出轮询并恢复按钮；最后一次快照仍是有效状态
          autoOpenPendingRef.current = false
          finish()
          return
        }
        pollTimerRef.current = window.setTimeout(() => {
          pollTimerRef.current = null
          void tick()
        }, START_POLL_MS)
      } catch (failure) {
        if (cancelled) {
          return
        }
        // 轮询失败要落到状态卡错误分支，不能一直停在「启动中」
        autoOpenPendingRef.current = false
        setPollError(normalizeHostError(failure))
        setStarting(false)
        // 顺手刷新 hook：重试期间 status.error 会一直保留，避免闪回旧 data
        reloadStatus()
      }
    }

    pollTimerRef.current = window.setTimeout(() => {
      pollTimerRef.current = null
      void tick()
    }, START_POLL_MS)

    return () => {
      cancelled = true
      if (pollTimerRef.current !== null) {
        window.clearTimeout(pollTimerRef.current)
        pollTimerRef.current = null
      }
    }
  }, [starting, host, reloadStatus, reloadLogs])

  // reload 结束后用 hook 里的新 data 替换 liveStatus；失败则让错误分支接管
  useEffect(() => {
    if (!awaitingReloadRef.current) {
      return
    }
    if (status.loading) {
      sawReloadLoadingRef.current = true
      return
    }
    if (!sawReloadLoadingRef.current) {
      return
    }
    awaitingReloadRef.current = false
    sawReloadLoadingRef.current = false
    setLiveStatus(null)
  }, [status.loading])

  /** 打开页面统一走主进程的 desktop.openUrl：渲染层拿不到 shell，也不能自己开窗口 */
  const openPage = useCallback(
    async (url: string) => {
      try {
        await host.request('desktop.openUrl', { url })
      } catch (failure) {
        notifyFailure(normalizeHostError(failure))
      }
    },
    [host, notifyFailure]
  )

  // 自动打开只跟「用户刚点过启动」绑定：页面加载时服务本来就在跑也不弹浏览器，
  // 否则桌面端每次启动都要抢一次系统焦点。开关只影响自动行为，手动按钮始终可用。
  useEffect(() => {
    if (!autoOpenPendingRef.current || !running) {
      return
    }
    // 这一次启动只兑现一次：如果此刻开关是关的，之后再把开关打开也不补弹
    autoOpenPendingRef.current = false
    if (!autoOpen) {
      return
    }
    const url = servicePageUrl(service?.listen)
    if (url !== null) {
      void openPage(url)
    }
  }, [autoOpen, openPage, running, service?.listen])

  /** 写操作一次一个：成功刷新状态与日志快照，失败完整交给 Toast，不吞错误 */
  const run = async (action: ServiceAction) => {
    if (busy !== null || starting || !ready) {
      return
    }
    if (action === 'start' ? !stopped : !running) {
      return
    }
    setBusy(action)
    setPollError(null)
    // 重新发起任何操作都先取消上一次没兑现的自动打开
    autoOpenPendingRef.current = false
    try {
      const result = await host.request(
        action === 'stop'
          ? 'service.stop'
          : action === 'restart'
            ? 'service.restart'
            : 'service.start'
      )
      // 只有用户点「启动服务」且请求成功，才允许在进入 running 后自动开页面
      if (action === 'start') {
        autoOpenPendingRef.current = true
      }
      if (action !== 'stop' && result.state === 'starting') {
        // 后端只保证 systemctl 已返回；先进入本地启动中，由轮询 effect 继续探测
        setStarting(true)
        reloadLogs()
      } else {
        reloadStatus()
        reloadLogs()
      }
    } catch (failure) {
      notifyFailure(normalizeHostError(failure))
    } finally {
      setBusy(null)
    }
  }

  const retryStatus = () => {
    setPollError(null)
    setLiveStatus(null)
    reloadStatus()
  }

  const retryLogs = () => {
    reloadLogs()
    reloadStatus()
  }

  return {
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
  }
}
