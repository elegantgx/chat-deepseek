import { ipcMain } from 'electron'
import type { HostReply } from '../ipc'
import type { BackendProcess } from './backend'
import { toHostError } from './errors'
import type { LocalMethods } from './local-methods'
import { getMainWindow } from './window'

/** 渲染层能用的 IPC 通道名，preload 里必须一致 */
const REQUEST_CHANNEL = 'host:request'
const EVENT_CHANNEL = 'host:event'

/** desktop.* 是主进程自己的设置，先于后端判空处理 */
const LOCAL_METHODS = new Set(['desktop.dataDir', 'desktop.dataDir.set', 'desktop.openUrl'])

export interface IpcOptions {
  backend: BackendProcess
  local: LocalMethods
}

export function registerIpc({ backend, local }: IpcOptions): void {
  ipcMain.handle(
    REQUEST_CHANNEL,
    async (_event, method: unknown, params: unknown): Promise<HostReply> => {
      if (typeof method !== 'string' || method === '') {
        return { ok: false, error: { code: 'invalid_request', message: 'method 必须是非空字符串' } }
      }
      if (LOCAL_METHODS.has(method)) {
        try {
          return { ok: true, result: await local.handle(method, params) }
        } catch (error) {
          return { ok: false, error: toHostError(error) }
        }
      }
      try {
        return { ok: true, result: await backend.request(method, params) }
      } catch (error) {
        return { ok: false, error: toHostError(error) }
      }
    }
  )
}

/** 主进程 -> 渲染层事件；窗口还没建好时静默丢弃，不缓存 */
export function sendToRenderer(method: string, params: unknown): void {
  const win = getMainWindow()
  if (!win || win.isDestroyed()) {
    return
  }
  win.webContents.send(EVENT_CHANNEL, method, params)
}
