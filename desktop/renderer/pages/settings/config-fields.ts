import type { ConfigFieldKey } from '../../../contract'
import {
  validateApiOrigin,
  validateBackupDir,
  validateListen,
  validatePublicUrl,
} from './validation'

export interface ConfigFieldSpec {
  key: ConfigFieldKey
  label: string
  placeholder: string
  validate: (value: string) => string | undefined
}

/**
 * 每个后端契约版本对应的 config 字段表。
 *
 * 桌面端和后端同包发行，正常只会命中当前版本；GUI 只读 `CONFIG_FIELDS`，
 * 不按“字段可能不存在”做判空。将来真的出现版本并存（例如 v2 改了字段），
 * 在这里加一行，并按 `system.capabilities.ipcVersion` 选表，而不是给每个
 * 字段/页面加可选分支。
 */
const CONFIG_FIELDS_V1: readonly ConfigFieldSpec[] = [
  {
    key: 'listen',
    label: '监听地址',
    placeholder: '127.0.0.1:8091',
    validate: validateListen,
  },
  {
    key: 'publicUrl',
    label: '公网地址',
    placeholder: 'HTTPS 反向代理时用，可留空',
    validate: validatePublicUrl,
  },
  {
    key: 'backupDir',
    label: '备份目录',
    placeholder: '留空使用默认目录',
    validate: validateBackupDir,
  },
  {
    key: 'apiOrigin',
    label: 'API 地址',
    placeholder: 'https://api.deepseek.com',
    validate: validateApiOrigin,
  },
]

export const CONFIG_FIELDS_BY_IPC_VERSION: Record<number, readonly ConfigFieldSpec[]> = {
  1: CONFIG_FIELDS_V1,
}

/** 与 Go `internal/ipc.IPCVersion` 对齐；同包发行时直接取当前行 */
export const CURRENT_IPC_VERSION = 1

export const CONFIG_FIELDS = CONFIG_FIELDS_BY_IPC_VERSION[CURRENT_IPC_VERSION]
