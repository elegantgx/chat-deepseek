import { useCallback, useEffect, useState } from 'react'
import { normalizeHostError, useHost, useRequest } from '../../app'
import type { HostError } from '../../app'
import type { DataDirState } from '../../../contract'
import { validateDataDir } from './validation'

export interface DataDirGroup {
  info: DataDirState | null
  readError: HostError | null
  loading: boolean
  reload: () => void
  draft: string
  update: (value: string) => void
  /** 环境变量覆盖时输入框禁用；这时不校验也不允许写 */
  editable: boolean
  envOverride: string | null
  restartRequired: boolean
  changed: boolean
  /** 后端 bad_request 优先于前端格式校验，二者都挂在同一个输入框下 */
  fieldError: string | undefined
  /** 信息未读回时的占位文案；读失败不拿空路径顶替 */
  placeholder: string
}

export interface DataDirSaveOutcome {
  failed: boolean
  restartRequired: boolean
  /** 需要 Toast 说明的失败；字段级错误已经挂回输入框，这里为 null */
  message: string | null
}

/** 环境变量覆盖属于既定原因，原样展示后端文案；其余失败必须点名是数据目录。 */
function failureText(error: HostError): string {
  if (error.code === 'unavailable') {
    return error.message
  }
  return `数据目录保存失败：${error.message || error.code}`
}

/**
 * 数据目录是主进程的启动参数，不属于 `config` 投影，所以单独读、单独写；
 * 保存动作交给 useSettingsForm 编排，保证一次「保存设置」里两个写入互不影响。
 */
export function useDataDir(): {
  state: DataDirGroup
  save: () => Promise<DataDirSaveOutcome>
  clearError: () => void
} {
  const host = useHost()
  const request = useRequest('desktop.dataDir')
  const info = request.data
  const [draft, setDraft] = useState('')
  const [baseline, setBaseline] = useState<string | null>(null)
  const [restartRequired, setRestartRequired] = useState(false)
  const [serverError, setServerError] = useState<string | undefined>(undefined)

  // 等主进程返回后再初始化；读失败时保持空值 + 禁用，不拿假路径顶替。
  useEffect(() => {
    if (info === null) {
      return
    }
    const initial = info.saved || info.current
    setBaseline(initial)
    setDraft(initial)
    setRestartRequired(info.restartRequired)
  }, [info])

  const envOverride = info?.envOverride ?? null
  const editable = info !== null && envOverride === null
  const validationError = editable ? validateDataDir(draft) : undefined
  const changed = editable && baseline !== null && draft.trim() !== baseline
  const placeholder =
    info !== null ? info.current : request.loading ? '正在读取…' : '读取数据目录失败'

  const clearError = useCallback(() => {
    setServerError(undefined)
  }, [])

  function update(value: string) {
    setDraft(value)
    setServerError((current) => (current === undefined ? current : undefined))
  }

  async function save(): Promise<DataDirSaveOutcome> {
    try {
      const result = await host.request('desktop.dataDir.set', {
        dataDir: draft.trim(),
      })
      const saved = result.saved || result.current
      setBaseline(saved)
      setDraft(saved)
      setRestartRequired(result.restartRequired)
      return { failed: false, restartRequired: result.restartRequired, message: null }
    } catch (failure) {
      const error = normalizeHostError(failure)
      if (error.code === 'bad_request' && error.message.startsWith('dataDir')) {
        setServerError(error.message)
        return { failed: true, restartRequired: false, message: null }
      }
      return { failed: true, restartRequired: false, message: failureText(error) }
    }
  }

  return {
    state: {
      info,
      readError: request.error,
      loading: request.loading,
      reload: request.reload,
      draft,
      update,
      editable,
      envOverride,
      restartRequired,
      changed,
      fieldError: serverError ?? validationError,
      placeholder,
    },
    save,
    clearError,
  }
}
