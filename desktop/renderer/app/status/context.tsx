import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import type { SystemStatus } from '../../../contract'
import { useHost } from '../host/context'
import { normalizeHostError } from '../host/errors'
import type { HostError } from '../host/errors'

/** 侧栏状态是全局的，写操作之后最多等这么久就能看到一致结果 */
const STATUS_POLL_MS = 5000

export interface ServiceStatusState {
  data: SystemStatus | null
  error: HostError | null
  loading: boolean
  reload: () => void
}

const ServiceStatusContext = createContext<ServiceStatusState | null>(null)

/**
 * 服务状态只有一份：外壳、设置页、服务页、备份页都读同一个请求。
 * 后台轮询走静默模式，不把 loading 翻回 true——否则每 5 秒所有页面的按钮都会闪一下禁用。
 */
export function ServiceStatusProvider({ children }: { children: ReactNode }) {
  const host = useHost()
  const [data, setData] = useState<SystemStatus | null>(null)
  const [error, setError] = useState<HostError | null>(null)
  const [loading, setLoading] = useState(true)

  const load = useCallback(
    async (silent: boolean) => {
      if (!silent) {
        setLoading(true)
      }
      try {
        const next = await host.request('system.status')
        setData(next)
        setError(null)
      } catch (failure) {
        setError(normalizeHostError(failure))
      } finally {
        setLoading(false)
      }
    },
    [host]
  )

  useEffect(() => {
    void load(false)
    const timer = window.setInterval(() => {
      void load(true)
    }, STATUS_POLL_MS)
    return () => {
      window.clearInterval(timer)
    }
  }, [load])

  const reload = useCallback(() => {
    void load(false)
  }, [load])

  const value = useMemo<ServiceStatusState>(
    () => ({ data, error, loading, reload }),
    [data, error, loading, reload]
  )

  return <ServiceStatusContext.Provider value={value}>{children}</ServiceStatusContext.Provider>
}

export function useServiceStatus(): ServiceStatusState {
  const status = useContext(ServiceStatusContext)
  if (!status) {
    throw new Error('useServiceStatus 必须在 ServiceStatusProvider 内使用')
  }
  return status
}
