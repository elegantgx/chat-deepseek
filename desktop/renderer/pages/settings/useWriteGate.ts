import { useCallback, useMemo, useRef } from 'react'

export interface WriteGate {
  tryAcquire: () => boolean
  release: () => void
}

/**
 * 配置、数据目录与服务安装共用一个在途标志：页面同一时刻只允许一个写请求。
 * 如果各模块各拿一把锁，「保存设置」和「安装服务」就能并发落盘。
 */
export function useWriteGate(): WriteGate {
  const inFlight = useRef(false)

  const tryAcquire = useCallback(() => {
    if (inFlight.current) {
      return false
    }
    inFlight.current = true
    return true
  }, [])

  const release = useCallback(() => {
    inFlight.current = false
  }, [])

  return useMemo(() => ({ tryAcquire, release }), [tryAcquire, release])
}
