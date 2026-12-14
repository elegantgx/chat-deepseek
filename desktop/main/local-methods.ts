/* oxlint-disable no-console */
import { shell } from 'electron'
import type { DataDirState, OkResult } from '../contract/types'
import type { HostErrorPayload } from '../ipc'
import { assertDataDirParentWritable, buildDataDirState, readDataDirInput } from './data-dir'
import { writeSavedDataDir } from './desktop-settings'

export interface LocalMethods {
  /** 只处理 registerIpc 白名单里的 desktop.* 方法 */
  handle(method: string, params: unknown): Promise<DataDirState | OkResult>
}

export interface LocalMethodsOptions {
  configDir: string
  /** 本次启动解析出的数据目录；保存新值不改变它 */
  currentDataDir: string
  envOverride: string | null
  /** 启动时从 desktop.json 读到的值；之后由本模块维护 */
  savedDataDir: string
}

/**
 * 主进程本地方法：不转发 Go、不走 /api/v1。
 * 它们必须比后端判空更早处理——否则后端没起来时设置页连「当前数据目录」都读不到，
 * 而这正是排障最需要的信息。
 */
export function createLocalMethods(options: LocalMethodsOptions): LocalMethods {
  const { configDir, currentDataDir, envOverride } = options
  let saved = options.savedDataDir

  function setDataDir(params: unknown): DataDirState {
    const target = readDataDirInput(params)
    // 环境变量优先于 desktop.json：写了也不会生效，还会让界面显示与启动参数对不上
    if (envOverride) {
      const failure: HostErrorPayload = {
        code: 'unavailable',
        message: '环境变量 CHAT_DEEPSEEK_DATA_DIR 已覆盖数据目录',
      }
      throw failure
    }
    assertDataDirParentWritable(target)
    writeSavedDataDir(configDir, target)
    saved = target
    console.log(`[desktop] 数据目录已保存为 ${target}，重启应用后生效`)
    return buildDataDirState(currentDataDir, saved, envOverride)
  }

  return {
    async handle(method, params) {
      if (method === 'desktop.openUrl') {
        return openExternalUrl(params)
      }
      if (method === 'desktop.dataDir.set') {
        return setDataDir(params)
      }
      return buildDataDirState(currentDataDir, saved, envOverride)
    },
  }
}

/** 校验 desktop.openUrl 的 params；不合法就抛 HostErrorPayload，message 以 url 开头 */
function readOpenUrlInput(params: unknown): string {
  const value =
    typeof params === 'object' && params !== null && !Array.isArray(params)
      ? (params as { url?: unknown }).url
      : undefined
  if (typeof value !== 'string' || value.trim() === '') {
    const failure: HostErrorPayload = { code: 'bad_request', message: 'url 必须是非空字符串' }
    throw failure
  }
  let parsed: URL
  try {
    parsed = new URL(value.trim())
  } catch {
    const failure: HostErrorPayload = { code: 'bad_request', message: 'url 不是合法的 URL' }
    throw failure
  }
  // 只放行网页：file:// / javascript: 之类不交给系统默认处理，避免变成任意本地打开。
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    const failure: HostErrorPayload = { code: 'bad_request', message: 'url 只接受 http/https 地址' }
    throw failure
  }
  return parsed.href
}

/** desktop.openUrl 的响应；打开失败属于系统层错误，不是用户输入问题 */
async function openExternalUrl(params: unknown): Promise<OkResult> {
  const url = readOpenUrlInput(params)
  try {
    await shell.openExternal(url)
    return { ok: true }
  } catch (error) {
    const failure: HostErrorPayload = {
      code: 'internal',
      message: `打开页面失败：${String(error)}`,
    }
    throw failure
  }
}
