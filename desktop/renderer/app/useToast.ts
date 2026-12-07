import { useCallback, useEffect, useRef, useState } from 'react'
import type { ToastTone } from '../ui'

interface ToastState {
  tone: ToastTone
  message: string
}

/**
 * 页面级 Toast：自动消失的节奏由页面调度（Toast 组件本身不带定时器）。
 * 同一条消息再次出现时重置计时；卸载时清掉定时器，避免 setState 落到已卸载的组件上。
 */
export function useToast(hideAfterMs = 3000): {
  toast: ToastState | null
  showToast: (tone: ToastTone, message: string) => void
} {
  const [toast, setToast] = useState<ToastState | null>(null)
  const timerRef = useRef<number | null>(null)

  const clearTimer = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current)
      timerRef.current = null
    }
  }, [])

  const showToast = useCallback(
    (tone: ToastTone, message: string) => {
      setToast({ tone, message })
      clearTimer()
      timerRef.current = window.setTimeout(() => {
        timerRef.current = null
        setToast(null)
      }, hideAfterMs)
    },
    [clearTimer, hideAfterMs]
  )

  useEffect(() => clearTimer, [clearTimer])

  return { toast, showToast }
}
