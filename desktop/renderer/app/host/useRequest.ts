import { useCallback, useEffect, useState } from 'react'
import type { MethodName, MethodParams, MethodResult } from '../../../contract'
import { useHost } from './context'
import { normalizeHostError } from './errors'
import type { HostError } from './errors'

export interface RequestState<T> {
  data: T | null
  error: HostError | null
  loading: boolean
  reload: () => void
}

/**
 * 读一次后端数据。params 用序列化后的值做依赖，避免调用方每帧传新对象把请求打爆。
 * enabled=false 时不动（比如等登录态确定之后再拉账户列表）。
 */
export function useRequest<M extends MethodName>(
  method: M,
  params?: MethodParams<M>,
  enabled = true
): RequestState<MethodResult<M>> {
  const host = useHost()
  const [data, setData] = useState<MethodResult<M> | null>(null)
  const [error, setError] = useState<HostError | null>(null)
  const [loading, setLoading] = useState(enabled)
  const [nonce, setNonce] = useState(0)
  const key = JSON.stringify(params ?? null)

  useEffect(() => {
    if (!enabled) {
      setLoading(false)
      return
    }
    let cancelled = false
    setLoading(true)
    // 方法表已经把 method/params/result 绑在一起，这里只是把可变参数收敛成一次调用
    const request = host.request as unknown as (
      method: M,
      params?: unknown
    ) => Promise<MethodResult<M>>
    request(method, params).then(
      (result) => {
        if (cancelled) {
          return
        }
        setData(result)
        setError(null)
        setLoading(false)
      },
      (failure: unknown) => {
        if (cancelled) {
          return
        }
        setError(normalizeHostError(failure))
        setLoading(false)
      }
    )
    return () => {
      cancelled = true
    }
    // params 以 key 参与依赖，见上
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [host, method, key, enabled, nonce])

  const reload = useCallback(() => {
    setNonce((value) => value + 1)
  }, [])

  return { data, error, loading, reload }
}

/** 订阅一个后端事件；handler 变化不会重订阅（放进 ref），避免调用方写 useCallback */
export function useHostEvent(method: string, handler: (params: unknown) => void): void {
  const host = useHost()
  const [handlerRef] = useState(() => ({ current: handler }))
  handlerRef.current = handler

  useEffect(() => {
    return host.onEvent((eventMethod, params) => {
      if (eventMethod === method) {
        handlerRef.current(params)
      }
    })
  }, [host, method, handlerRef])
}
