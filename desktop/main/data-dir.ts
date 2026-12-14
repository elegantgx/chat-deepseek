import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import type { DataDirState } from '../contract/types'
import type { HostErrorPayload } from '../ipc'
import { readSavedDataDir } from './desktop-settings'
import { legacyDataDir, migrateLegacyDataDir } from './migrations'
import { resolveDefaultDataDir } from './paths'

export interface ResolvedDataDir {
  /** 本次启动真正传给 Go 的目录 */
  current: string
  /** desktop.json 里保存的值；空串表示未设置 */
  saved: string
  /** CHAT_DEEPSEEK_DATA_DIR 的解析值；非 null 时界面不能改 */
  envOverride: string | null
  /** 本次启动是否把旧 `<configDir>/data` rename 到了新位置 */
  migrated: boolean
}

/** CHAT_DEEPSEEK_DATA_DIR 的解析后路径；没设置（含空串，和旧行为一致）时为 null */
export function envDataDirOverride(env: NodeJS.ProcessEnv = process.env): string | null {
  const override = env.CHAT_DEEPSEEK_DATA_DIR
  return override ? path.resolve(override) : null
}

/**
 * 数据目录解析优先级：CHAT_DEEPSEEK_DATA_DIR > desktop.json 的 dataDir > 平台默认。
 * 老用户升级时 `<configDir>/data` 还在：只有确认没人占用时才自动 rename 到新默认值，
 * 任何一项安全条件不满足就继续用旧目录——迁移可以不做，数据不能丢。
 */
export function resolveDataDir(
  configDir: string,
  platform: NodeJS.Platform = process.platform,
  env: NodeJS.ProcessEnv = process.env,
  home: string = os.homedir()
): ResolvedDataDir {
  const envOverride = envDataDirOverride(env)
  if (envOverride) {
    return { current: envOverride, saved: '', envOverride, migrated: false }
  }

  const saved = readSavedDataDir(configDir)
  if (saved !== '') {
    return { current: path.resolve(saved), saved, envOverride: null, migrated: false }
  }

  const target = resolveDefaultDataDir(platform, configDir, env, home)
  const migration = migrateLegacyDataDir({
    legacy: legacyDataDir(configDir),
    target,
    configDir,
    platform,
    env,
  })
  return { current: migration.current, saved: '', envOverride: null, migrated: migration.migrated }
}

export function buildDataDirState(
  current: string,
  saved: string,
  envOverride: string | null
): DataDirState {
  return {
    current,
    saved,
    envOverride,
    // 路径写法不同（末尾斜杠、..）不算变更，按解析后的真实路径比较
    restartRequired: saved !== '' && path.resolve(saved) !== current,
  }
}

/**
 * 目标数据目录本次不创建（下一次启动 Go 侧会建），但父目录不可写时保存必然无效，
 * 现在就报出具体路径，别让用户重启后才发现起不来。
 */
export function assertDataDirParentWritable(dataDir: string): void {
  if (fs.existsSync(dataDir)) {
    return
  }
  const parent = path.dirname(dataDir)
  try {
    // 父路径存在但其实是文件时 access(W_OK) 也会过，必须确认它是目录
    if (!fs.statSync(parent).isDirectory()) {
      throw new Error('not a directory')
    }
    fs.accessSync(parent, fs.constants.W_OK)
  } catch {
    const failure: HostErrorPayload = {
      code: 'internal',
      message: `数据目录的父目录不可写：${parent}`,
    }
    throw failure
  }
}

/** 校验 desktop.dataDir.set 的 params；不合法就抛 HostErrorPayload，外层 toHostError 原样收敛 */
export function readDataDirInput(params: unknown): string {
  const value =
    typeof params === 'object' && params !== null
      ? (params as { dataDir?: unknown }).dataDir
      : undefined
  if (typeof value !== 'string' || value.trim() === '') {
    const failure: HostErrorPayload = { code: 'bad_request', message: 'dataDir 必须是非空字符串' }
    throw failure
  }
  const input = value.trim()
  if (!path.isAbsolute(input)) {
    const failure: HostErrorPayload = { code: 'bad_request', message: 'dataDir 必须是绝对路径' }
    throw failure
  }
  // 存规范化路径：`~/x` 由渲染层展开，这里只负责去掉 `..` 和重复分隔符
  return path.resolve(input)
}
