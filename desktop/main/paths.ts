/* oxlint-disable no-console */
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { app } from 'electron'

/** 与 `app.setName` 保持一致；不要从 package.json 再读一遍名字 */
const APP_DIR = 'chat-deepseek'

function windowsLocalAppData(env: NodeJS.ProcessEnv, home: string): string {
  return env.LOCALAPPDATA || path.join(home, 'AppData', 'Local')
}

/**
 * 缓存根：Linux 用 XDG_CACHE_HOME，macOS 用 ~/Library/Caches，Windows 用 LOCALAPPDATA。
 * Windows 的 data 与 cache 都放 LocalAppData，配置仍留 Roaming 的配置目录。
 */
export function resolveCacheDir(
  platform: NodeJS.Platform,
  env: NodeJS.ProcessEnv,
  home: string
): string {
  if (platform === 'darwin') {
    return path.join(home, 'Library', 'Caches', APP_DIR)
  }
  if (platform === 'win32') {
    return path.join(windowsLocalAppData(env, home), APP_DIR, 'cache')
  }
  const xdg = env.XDG_CACHE_HOME
  const base = xdg && path.isAbsolute(xdg) ? xdg : path.join(home, '.cache')
  return path.join(base, APP_DIR)
}

/**
 * 数据目录默认值。
 * - Linux：XDG data（~/.local/share）；附件、数据库、备份都不该在 ~/.config。
 * - macOS：Application Support 本来就是应用数据目录，保持配置目录下。
 * - Windows：Roaming 的配置目录只放配置；大块数据放 LOCALAPPDATA（Local），
 *   避免被漫游配置同步、撑爆企业环境的 Roaming 配额。
 */
export function resolveDefaultDataDir(
  platform: NodeJS.Platform,
  configDir: string,
  env: NodeJS.ProcessEnv,
  home: string
): string {
  if (platform === 'darwin') {
    return path.join(configDir, 'data')
  }
  if (platform === 'win32') {
    return path.join(windowsLocalAppData(env, home), APP_DIR, 'data')
  }
  const xdg = env.XDG_DATA_HOME
  const base = xdg && path.isAbsolute(xdg) ? xdg : path.join(home, '.local', 'share')
  return path.join(base, APP_DIR, 'data')
}

export interface SessionPaths {
  /** 配置根：只放 desktop.json；空目录会在启动阶段删掉 */
  configDir: string
  /** Chromium 会话、崩溃转储、单实例锁等运行期状态 */
  cacheDir: string
}

/**
 * 在任何 Chromium 会话启动前重定向 userData / sessionData / crashDumps。
 * 这些路径必须在 ready 之前设置；目录不存在时 setPath 会抛，所以先建。
 * 失败只降级为默认位置，不让应用起不来。
 */
export function preparePaths(): SessionPaths {
  // 用官方 API 取配置目录（会跟随 --user-data-dir），代价是它会把这个目录建出来；
  // 组合根在进程退出时调用 removeEmptyConfigDir 把空目录删掉。
  const configDir = app.getPath('userData')
  const cacheDir = resolveCacheDir(process.platform, process.env, os.homedir())

  try {
    fs.mkdirSync(cacheDir, { recursive: true, mode: 0o700 })
    app.setPath('sessionData', cacheDir)
  } catch (error) {
    console.warn(`[paths] 无法把会话缓存改到 ${cacheDir}，继续使用默认位置：${String(error)}`)
  }

  const crashDir = path.join(cacheDir, 'crash')
  try {
    fs.mkdirSync(crashDir, { recursive: true, mode: 0o700 })
    app.setPath('crashDumps', crashDir)
  } catch (error) {
    console.warn(`[paths] 无法把崩溃转储改到 ${crashDir}：${String(error)}`)
  }

  // 单实例锁也落在 userData；没有 desktop.json 时没必要让它留在配置目录。
  try {
    app.setPath('userData', cacheDir)
  } catch (error) {
    console.warn(`[paths] 无法把运行期 userData 改到 ${cacheDir}：${String(error)}`)
  }

  return { configDir, cacheDir }
}
