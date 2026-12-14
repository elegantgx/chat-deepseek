/* oxlint-disable no-console */
import fs from 'node:fs'
import path from 'node:path'
import type { HostErrorPayload } from '../ipc'

/** 桌面端自己的设置文件（配置目录下）；只描述主进程怎么启动 Go，不是服务端配置 */
const DESKTOP_SETTINGS_FILE = 'desktop.json'

export function desktopSettingsPath(configDir: string): string {
  return path.join(configDir, DESKTOP_SETTINGS_FILE)
}

/**
 * 读 desktop.json 里的 dataDir。文件不存在、JSON 坏了、字段不合法都按「未设置」处理：
 * 这是辅助设置，不能因为它坏了让整个应用起不来（坏了只留一行 stderr，方便定位）。
 */
export function readSavedDataDir(configDir: string): string {
  const file = desktopSettingsPath(configDir)
  let raw: string
  try {
    raw = fs.readFileSync(file, 'utf8')
  } catch (error) {
    // 没保存过时 ENOENT 是常态，不打日志；权限、目录被占之类才需要留痕
    if ((error as NodeJS.ErrnoException).code !== 'ENOENT') {
      console.warn(`[desktop] 读取设置失败 ${file}，按未设置处理：${String(error)}`)
    }
    return ''
  }
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    console.warn(`[desktop] 设置文件不是合法 JSON，按未设置处理：${file}`)
    return ''
  }
  const saved =
    typeof parsed === 'object' && parsed !== null
      ? (parsed as { dataDir?: unknown }).dataDir
      : undefined
  if (typeof saved !== 'string' || saved.trim() === '') {
    console.warn(`[desktop] 设置文件里的 dataDir 不是非空字符串，按未设置处理：${file}`)
    return ''
  }
  return saved
}

/** 原子写 desktop.json：同目录临时文件 + rename，进程中断也不会留下半截 JSON */
export function writeSavedDataDir(configDir: string, dataDir: string): void {
  const file = desktopSettingsPath(configDir)
  const dir = path.dirname(file)
  try {
    fs.mkdirSync(dir, { recursive: true })
  } catch (error) {
    const failure: HostErrorPayload = {
      code: 'internal',
      message: `无法创建设置目录 ${dir}：${String(error)}`,
    }
    throw failure
  }
  const temp = `${file}.${process.pid}.tmp`
  try {
    fs.writeFileSync(temp, `${JSON.stringify({ dataDir }, null, 2)}\n`, 'utf8')
    fs.renameSync(temp, file)
  } catch (error) {
    try {
      fs.rmSync(temp, { force: true })
    } catch {
      // 临时文件清不掉不影响报错；下次保存在同一路径覆盖
    }
    const failure: HostErrorPayload = {
      code: 'internal',
      message: `写入设置失败 ${file}：${String(error)}`,
    }
    throw failure
  }
}
