/* oxlint-disable no-console */
import { BrowserWindow, Menu, app, nativeTheme } from 'electron'
import { BackendProcess } from './backend'
import { resolveDataDir } from './data-dir'
import { installGpuPolicy } from './gpu'
import { registerIpc, sendToRenderer } from './ipc'
import { createLocalMethods } from './local-methods'
import { cleanLegacyCaches, removeEmptyConfigDir } from './migrations'
import { preparePaths } from './paths'
import { trace } from './trace'
import { applyWindowBackground, createMainWindow, focusMainWindow } from './window'

/**
 * 主进程组合根：只负责按顺序装配路径、GPU 策略、后端进程、IPC 与窗口。
 * 具体行为在各自模块里，不在这里堆业务分支。
 */
export function run(entryDir: string): void {
  // 内部名保持 chat-deepseek：配置/数据目录由它派生；安装名与窗口标题另用 Deepchat。
  app.setName('chat-deepseek')

  // 必须先于单实例锁：锁文件写在 userData 下，这里把运行期状态改到缓存目录。
  // getPath('userData') 会创建配置目录；空目录只在退出时删，运行期间不动。
  const paths = preparePaths()
  process.on('exit', () => {
    removeEmptyConfigDir(paths.configDir)
  })

  // 单实例：两个进程会各自 spawn 一个 Go 后端，锁失败方直接退出
  const gotLock = app.requestSingleInstanceLock()
  trace('single-instance-lock', gotLock)
  if (!gotLock) {
    console.error(
      "[main] 已有实例在运行，本次启动退出。若看不到窗口，先执行： pkill -f '[d]esktop/dist/main.js'"
    )
    app.quit()
    return
  }

  installGpuPolicy(paths.cacheDir)
  // 兼容性清理单独成函数：路径准备只负责目录，不在里面夹带迁移
  cleanLegacyCaches(paths.configDir)
  const data = resolveDataDir(paths.configDir)
  trace(
    'data-dir',
    `current=${data.current}`,
    `saved=${data.saved || '(未设置)'}`,
    `envOverride=${data.envOverride ?? '(未设置)'}`,
    `migrated=${data.migrated}`
  )

  let backend: BackendProcess | null = null

  app.on('before-quit', () => trace('before-quit'))
  app.on('will-quit', () => trace('will-quit'))
  app.on('quit', () => trace('quit'))
  process.on('exit', (code) => trace('process-exit', code))

  app.on('second-instance', () => {
    trace('second-instance-handler')
    focusMainWindow()
  })

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') {
      app.quit()
    }
  })

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createMainWindow(entryDir)
    }
  })

  // 先杀子进程再让进程退出；不等它收尾，避免关闭卡住
  app.on('before-quit', () => {
    backend?.stop()
  })

  nativeTheme.on('updated', applyWindowBackground)

  app.whenReady().then(
    () => {
      // 去掉 Electron 默认的 File/Edit/View/Window 菜单：在 Linux 上它会渲染成窗口内的一条
      // 老式菜单栏，是最容易让应用显得"上个时代"的一处。快捷键另在窗口层注册。
      Menu.setApplicationMenu(null)

      const local = createLocalMethods({
        configDir: paths.configDir,
        currentDataDir: data.current,
        envOverride: data.envOverride,
        savedDataDir: data.saved,
      })
      backend = new BackendProcess(sendToRenderer, data.current)
      backend.start()
      registerIpc({ backend, local })
      createMainWindow(entryDir)
    },
    (error: unknown) => {
      console.error('[main] 初始化失败：', error)
      app.exit(1)
    }
  )
}
