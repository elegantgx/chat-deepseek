import { useLayoutEffect, useRef, useState } from 'react'
import type { RefObject } from 'react'

/** LogPane 的卡头 44 + 收口 40，剩余高度全部给日志区 */
const LOG_CARD_CHROME = 44 + 40

/**
 * 日志区高度跟随卡片实际尺寸，而不是窗口：侧栏折叠、窗口缩放都会改变卡片高度。
 * ResizeObserver 比监听 window.resize 更准，也不需要知道谁来触发重排。
 */
export function useLogHeight(): {
  logAreaRef: RefObject<HTMLDivElement>
  logHeight: number
} {
  // 0 只是首帧占位，布局测量后立刻替换成实际剩余高度
  const [logHeight, setLogHeight] = useState(0)
  const logAreaRef = useRef<HTMLDivElement | null>(null)

  useLayoutEffect(() => {
    const node = logAreaRef.current
    if (!node) {
      return
    }
    const sync = () => {
      const next = Math.max(0, Math.round(node.clientHeight) - LOG_CARD_CHROME)
      setLogHeight((current) => (current === next ? current : next))
    }
    sync()
    const observer = new ResizeObserver(sync)
    observer.observe(node)
    return () => {
      observer.disconnect()
    }
  }, [])

  return { logAreaRef, logHeight }
}
