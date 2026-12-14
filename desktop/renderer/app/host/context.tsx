import { createContext, useContext } from 'react'
import type { ReactNode } from 'react'
import type { HostClient } from '../../../contract'

/**
 * 页面只通过这里拿后端能力。值来自 preload 注入的 `window.host`：
 * 渲染层永远跑在 Electron 里，没有浏览器替身，也没有第二条数据通路。
 */
const HostContext = createContext<HostClient | null>(null)

export function HostProvider({ children }: { children: ReactNode }) {
  const injected = window.host
  if (!injected) {
    // 直接用浏览器打开 renderer/index.html 才会走到这里；没有后端就没有页面可画
    throw new Error('window.host 不存在：桌面端页面必须在 Electron 中运行')
  }
  return (
    <HostContext.Provider value={injected as unknown as HostClient}>
      {children}
    </HostContext.Provider>
  )
}

export function useHost(): HostClient {
  const host = useContext(HostContext)
  if (!host) {
    throw new Error('useHost 必须在 HostProvider 内使用')
  }
  return host
}
