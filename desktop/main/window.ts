/* oxlint-disable no-console */
import path from 'node:path'
import { BrowserWindow, app, nativeTheme } from 'electron'
import { trace } from './trace'

/** 与原生主题保持一致的窗口底色，避免加载期白闪 */
const DARK_BACKGROUND = '#1f1f1f'
const LIGHT_BACKGROUND = '#ffffff'

let mainWindow: BrowserWindow | null = null

export function getMainWindow(): BrowserWindow | null {
  return mainWindow
}

export function createMainWindow(entryDir: string): void {
  const win = new BrowserWindow({
    title: 'Deepchat',
    width: 1280,
    height: 800,
    minWidth: 1024,
    minHeight: 680,
    // 先隐藏：ready-to-show 再显示，避免白闪
    show: false,
    backgroundColor: nativeTheme.shouldUseDarkColors ? DARK_BACKGROUND : LIGHT_BACKGROUND,
    webPreferences: {
      preload: path.join(entryDir, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
    },
  })
  mainWindow = win
  trace('window-created', `visible=${win.isVisible()}`)
  win.once('ready-to-show', () => trace('ready-to-show'))
  win.once('show', () => trace('window-shown'))
  win.once('closed', () => trace('window-closed'))
  win.webContents.once('did-finish-load', () => trace('did-finish-load'))
  win.webContents.on('did-fail-load', (_event, code, description, url) => {
    console.error('[window] 加载失败', code, description, url)
  })
  win.webContents.on('preload-error', (_event, preloadPath, error) => {
    console.error('[window] preload 失败', preloadPath, error)
  })
  win.webContents.on('render-process-gone', (_event, details) => {
    console.error('[window] 渲染进程退出', details.reason, `exit=${details.exitCode}`)
  })

  // ready-to-show 和首帧绘制绑定：GPU 初始化失败时它永远不触发，
  // 进程就会「活着但没有窗口」。渲染层加载完成后兜底等一下，仍没显示就强制 show。
  let shown = false
  let showFallback: NodeJS.Timeout | null = null
  const showWindow = (): void => {
    if (shown) {
      return
    }
    shown = true
    if (showFallback) {
      clearTimeout(showFallback)
      showFallback = null
    }
    win.show()
  }
  win.once('ready-to-show', showWindow)
  win.webContents.once('did-finish-load', () => {
    showFallback = setTimeout(() => {
      if (!win.isVisible()) {
        console.warn('[window] ready-to-show 超时，强制显示窗口')
        showWindow()
      }
    }, 2500)
  })
  win.once('closed', () => {
    if (showFallback) {
      clearTimeout(showFallback)
      showFallback = null
    }
    mainWindow = null
  })

  // 默认菜单被去掉后，开发时用 F12 打开 DevTools（生产不注册）
  if (!app.isPackaged) {
    win.webContents.on('before-input-event', (_event, input) => {
      if (input.type === 'keyDown' && input.key === 'F12') {
        win.webContents.toggleDevTools()
      }
    })
  }

  // 开发时可选指到 rspack dev server（8092）拿 HMR；生产始终走打包好的 file://
  const devServerUrl = app.isPackaged ? undefined : process.env.CHAT_DEEPSEEK_RENDERER_URL
  if (devServerUrl) {
    console.log(`[main] 加载 dev server：${devServerUrl}`)
    void win.loadURL(devServerUrl)
  } else {
    void win.loadFile(path.join(entryDir, 'renderer', 'index.html'))
  }
}

/** 第二个实例只唤起已有窗口；Linux 上 show() 不一定抢到焦点，需要显式置顶 */
export function focusMainWindow(): void {
  const win = mainWindow
  if (!win) {
    return
  }
  if (win.isMinimized()) {
    win.restore()
  }
  win.show()
  win.moveTop()
  app.focus({ steal: true })
  win.focus()
}

/** 系统主题切换时更新窗口底色，新页面加载前不会闪回另一种底色 */
export function applyWindowBackground(): void {
  mainWindow?.setBackgroundColor(
    nativeTheme.shouldUseDarkColors ? DARK_BACKGROUND : LIGHT_BACKGROUND
  )
}
