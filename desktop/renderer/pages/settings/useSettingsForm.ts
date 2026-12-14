import { useEffect, useState } from 'react'
import { normalizeHostError, useHost, useRequest } from '../../app'
import type { HostError } from '../../app'
import type { ConfigFieldKey, ConfigPatch, ConfigProjection } from '../../../contract'
import type { ToastTone } from '../../ui'
import { useDataDir } from './useDataDir'
import type { DataDirGroup } from './useDataDir'
import type { WriteGate } from './useWriteGate'
import { CONFIG_FIELDS } from './config-fields'

export type DraftField = ConfigFieldKey
export type Draft = Record<DraftField, string>
export type FieldErrors = Partial<Record<DraftField, string>>

export interface SettingsFormGroup {
  ready: boolean
  configError: HostError | null
  configLoading: boolean
  reloadConfig: () => void
  draft: Draft
  updateField: (field: DraftField, value: string) => void
  /** 前端校验与 config.set 的字段错误合并，后端文案优先 */
  errors: FieldErrors
  /** 配置未读回时的占位文案 */
  placeholder: string
}

export interface SettingsActions {
  saving: boolean
  dirty: boolean
  hasErrors: boolean
  saveTitle: string | undefined
  save: () => Promise<void>
}

interface UseSettingsFormOptions {
  showToast: (tone: ToastTone, message: string) => void
  writeGate: WriteGate
}

function emptyDraft(): Draft {
  const draft = {} as Draft
  for (const field of CONFIG_FIELDS) {
    draft[field.key] = ''
  }
  return draft
}

function draftFrom(config: ConfigProjection): Draft {
  const draft = {} as Draft
  for (const field of CONFIG_FIELDS) {
    draft[field.key] = config[field.key]
  }
  return draft
}

/**
 * 只把改过的字段放进 `config.set`：后端按字段合并，没动的字段不该被前端的
 * trim / 补全规则重新写一遍。用 trim 后的值比较，避免只多一个空格也被当成改动。
 */
function changedFields(baseline: ConfigProjection, draft: Draft): ConfigPatch | null {
  const patch: ConfigPatch = {}
  for (const field of CONFIG_FIELDS) {
    const value = draft[field.key].trim()
    if (value !== baseline[field.key]) {
      patch[field.key] = value
    }
  }
  return Object.keys(patch).length === 0 ? null : patch
}

/**
 * 后端的 `bad_request` 文案以字段名开头（见 internal/ipc/config_write.go），
 * 这里按前缀挂回输入框；认不出的 message 由调用方走 Toast，不能丢。
 */
function badRequestFields(message: string): FieldErrors | null {
  for (const field of CONFIG_FIELDS) {
    if (message.startsWith(field.key)) {
      const errors: FieldErrors = {}
      errors[field.key] = message
      return errors
    }
  }
  return null
}

function clearFieldError(errors: FieldErrors, field: DraftField): FieldErrors {
  if (errors[field] === undefined) {
    return errors
  }
  return { ...errors, [field]: undefined }
}

/** 配置与数据目录是两个独立写入，失败文案必须点名是哪一项。 */
function saveFailureText(error: HostError): string {
  return `配置保存失败：${error.message || error.code}`
}

/**
 * 设置页的草稿、校验与保存都在这里。
 * 保存时 `config.set` 与 `desktop.dataDir.set` 是两个独立写入：一个失败不能挡住
 * 另一个，最后再用一条 Toast 点名失败项。
 */
export function useSettingsForm({ showToast, writeGate }: UseSettingsFormOptions): {
  form: SettingsFormGroup
  dataDir: DataDirGroup
  actions: SettingsActions
} {
  const host = useHost()
  const configState = useRequest('config.get')
  const { state: dataDir, save: saveDataDir, clearError: clearDataDirError } = useDataDir()
  const config = configState.data
  const configError = configState.error

  const [baseline, setBaseline] = useState<ConfigProjection | null>(null)
  const [draft, setDraft] = useState<Draft>(emptyDraft)
  const [serverErrors, setServerErrors] = useState<FieldErrors>({})
  const [saving, setSaving] = useState(false)

  // config.get 回来后才允许编辑：加载中与读取失败时表单保持空值 + 禁用。
  useEffect(() => {
    if (config === null) {
      return
    }
    setBaseline(config)
    setDraft(draftFrom(config))
    setServerErrors({})
    // 原实现用同一个错误表，重读配置会一并清掉数据目录的字段错误
    clearDataDirError()
  }, [config, clearDataDirError])

  const ready = baseline !== null
  const errors: FieldErrors = {}
  for (const field of CONFIG_FIELDS) {
    const serverError = serverErrors[field.key]
    errors[field.key] = serverError ?? (ready ? field.validate(draft[field.key]) : undefined)
  }
  const hasErrors =
    CONFIG_FIELDS.some((field) => errors[field.key] !== undefined) ||
    dataDir.fieldError !== undefined
  const patch = baseline === null ? null : changedFields(baseline, draft)
  const dirty = patch !== null || dataDir.changed
  const placeholder = configError === null ? '正在读取配置…' : '读取配置失败'
  const saveTitle = !ready
    ? configError === null
      ? '正在读取配置'
      : '读取配置失败'
    : !dirty
      ? '没有未保存的更改'
      : undefined

  function updateField(field: DraftField, value: string) {
    setDraft((current) => ({ ...current, [field]: value }))
    setServerErrors((current) => clearFieldError(current, field))
  }

  async function handleSave() {
    if (!ready || !dirty || hasErrors) {
      return
    }
    if (!writeGate.tryAcquire()) {
      return
    }
    setSaving(true)
    setServerErrors({})

    const problems: string[] = []
    let failed = false
    let restartRequired = false

    try {
      if (patch !== null) {
        try {
          const result = await host.request('config.set', patch)
          setBaseline(result)
          setDraft(draftFrom(result))
        } catch (failure) {
          failed = true
          const error = normalizeHostError(failure)
          const fields = error.code === 'bad_request' ? badRequestFields(error.message) : null
          if (fields === null) {
            problems.push(saveFailureText(error))
          } else {
            setServerErrors(fields)
          }
        }
      }

      if (dataDir.changed) {
        const outcome = await saveDataDir()
        if (outcome.failed) {
          failed = true
          if (outcome.message !== null) {
            problems.push(outcome.message)
          }
        }
        restartRequired = outcome.restartRequired
      }

      if (!failed) {
        showToast('success', restartRequired ? '数据目录已保存，重启应用后生效' : '设置已保存')
      } else if (problems.length > 0) {
        showToast('error', problems.join('；'))
      }
    } finally {
      writeGate.release()
      setSaving(false)
    }
  }

  return {
    form: {
      ready,
      configError,
      configLoading: configState.loading,
      reloadConfig: configState.reload,
      draft,
      updateField,
      errors,
      placeholder,
    },
    dataDir,
    actions: {
      saving,
      dirty,
      hasErrors,
      saveTitle,
      save: handleSave,
    },
  }
}
