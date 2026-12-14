import { useCallback, useEffect, useRef, useState } from 'react'
import { normalizeHostError, useHost, useRequest } from '../../app'
import type { ToastTone } from '../../ui'

interface UseSessionOptions {
  showToast: (tone: ToastTone, text: string) => void
}

export function useSession({ showToast }: UseSessionOptions) {
  const host = useHost()
  const whoami = useRequest('auth.whoami')
  const { reload: reloadWhoami } = whoami
  const [sessionBusy, setSessionBusy] = useState(false)
  // 登录 / 退出的在途标记也放 ref：whoami 重新拉取期间 state 可能还没刷新
  const sessionBusyRef = useRef(false)

  // 登录 / 退出后等 whoami 回来再解除禁用，避免在登录卡与账户视图之间重复点击
  useEffect(() => {
    if (whoami.loading || !sessionBusyRef.current) {
      return
    }
    sessionBusyRef.current = false
    setSessionBusy(false)
  }, [whoami.loading])

  const handleSessionLost = useCallback(() => {
    reloadWhoami()
  }, [reloadWhoami])

  const beginSession = (): boolean => {
    if (sessionBusyRef.current) {
      return false
    }
    sessionBusyRef.current = true
    setSessionBusy(true)
    return true
  }

  const endSession = () => {
    sessionBusyRef.current = false
    setSessionBusy(false)
  }

  const login = async (username: string, password: string): Promise<string | null> => {
    if (!beginSession()) {
      return '操作进行中，请稍候'
    }
    try {
      await host.request('auth.login', { username: username.trim(), password })
    } catch (failure) {
      endSession()
      const error = normalizeHostError(failure)
      if (error.code === 'unauthenticated') {
        return '用户名或密码错误'
      }
      showToast('error', `${error.code}: ${error.message}`)
      return '登录失败，请稍后重试'
    }
    // 成功后以 whoami 为准确认会话，列表会在 authenticated 为 true 后自行拉取
    showToast('success', `欢迎回来，${username.trim()}`)
    reloadWhoami()
    return null
  }

  const setup = async (username: string, password: string): Promise<string | null> => {
    if (!beginSession()) {
      return '操作进行中，请稍候'
    }
    try {
      await host.request('auth.setup', { username, password })
    } catch (failure) {
      endSession()
      const error = normalizeHostError(failure)
      if (error.code === 'bad_request') {
        return error.message
      }
      // conflict：数据目录已被别处初始化，或用户名已被占用；internal：用户可能已创建
      // 但会话没写成。两种情况都以 whoami 为准确认状态，避免停在已经没有意义的创建表单上。
      reloadWhoami()
      if (error.code === 'conflict') {
        return error.message
      }
      showToast('error', `${error.code}: ${error.message}`)
      return '创建失败，请稍后重试'
    }
    showToast('success', `已创建第一个用户 ${username.trim()}`)
    reloadWhoami()
    return null
  }

  const logout = async () => {
    if (!beginSession()) {
      return
    }
    try {
      await host.request('auth.logout')
    } catch (failure) {
      endSession()
      const error = normalizeHostError(failure)
      showToast('error', `${error.code}: ${error.message}`)
      return
    }
    showToast('success', '已退出登录')
    reloadWhoami()
  }

  return {
    whoami: {
      data: whoami.data,
      error: whoami.error,
      loading: whoami.loading,
      reload: reloadWhoami,
    },
    busy: sessionBusy,
    sessionLost: handleSessionLost,
    actions: { login, setup, logout },
  }
}
