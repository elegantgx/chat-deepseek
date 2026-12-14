import { useEffect, useRef, useState } from 'react'
import {
  normalizeHostError,
  serviceModeLabel,
  serviceStateLabel,
  useHost,
  useServiceStatus,
} from '../../app'
import type { HostError } from '../../app'
import type { ToastTone } from '../../ui'
import type { StatusKind } from '../../ui'
import type { WriteGate } from './useWriteGate'

export interface ServiceViewGroup {
  status: StatusKind
  statusLabel: string
  modeLabel: string
  /** 管理方式同一行里的简短说明；空串表示不需要补充 */
  modeHint: string
  modeWarn: boolean
  supported: boolean
  installed: boolean
  ready: boolean
  installLabel: string
  uninstallBusy: boolean
}

export interface InstallState {
  open: boolean
  wasInstalled: boolean
  wasRunning: boolean
  enable: boolean
  start: boolean
  busy: boolean
  warnings: string[]
  error: string | null
  primaryLabel: string
  startLabel: string
  finishedWithWarnings: boolean
  setEnable: (enabled: boolean) => void
  setStart: (enabled: boolean) => void
  openDialog: () => void
  close: () => void
  submit: () => Promise<void>
}

export interface LingerState {
  enabled: boolean
  command: string
  copied: boolean
  copy: () => Promise<void>
}

export interface UninstallState {
  open: boolean
  busy: boolean
  openDialog: () => void
  close: () => void
  confirm: () => Promise<void>
}

export interface ServiceMeta {
  version: string | undefined
  dataDir: string | undefined
  listen: string | undefined
}

export interface ServiceUnit {
  view: ServiceViewGroup
  install: InstallState
  linger: LingerState
  uninstall: UninstallState
  meta: ServiceMeta
  /** 安装与卸载是否有一个在途；保存按钮还要把 saving 并进来 */
  busy: boolean
}

interface UseServiceUnitOptions {
  showToast: (tone: ToastTone, message: string) => void
  writeGate: WriteGate
}

/** `unavailable` 是后端给的可读原因（unit 已存在、没有 systemd…），原样展示。 */
function serviceFailureText(error: HostError): string {
  if (error.code === 'unavailable') {
    return error.message
  }
  if (error.code === 'internal') {
    return `服务操作失败：${error.message}`
  }
  return error.message || `服务操作失败（${error.code}）`
}

/** file:// 下 navigator.clipboard 可能不可用，失败后回落到 execCommand('copy') */
async function writeClipboard(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    // 权限被拒或不在安全上下文，交给下面的旧路径
  }
  try {
    const field = document.createElement('textarea')
    field.value = text
    field.setAttribute('readonly', '')
    field.style.position = 'fixed'
    field.style.top = '0'
    field.style.opacity = '0'
    document.body.appendChild(field)
    try {
      field.select()
      return document.execCommand('copy')
    } finally {
      field.remove()
    }
  } catch {
    return false
  }
}

/**
 * 系统服务单元的安装 / 卸载、对话框状态与 linger 提示。
 * 状态统一读 `useServiceStatus()`，不再单独打一份 system.status。
 */
export function useServiceUnit({ showToast, writeGate }: UseServiceUnitOptions): ServiceUnit {
  const host = useHost()
  const statusState = useServiceStatus()
  const systemStatus = statusState.data
  const statusError = statusState.error

  const [uninstallBusy, setUninstallBusy] = useState(false)
  const [installOpen, setInstallOpen] = useState(false)
  /** 打开对话框时的安装/运行态：安装成功后状态会变，文案不能跟着跳成「更新」 */
  const [installWasInstalled, setInstallWasInstalled] = useState(false)
  const [installWasRunning, setInstallWasRunning] = useState(false)
  const [installEnable, setInstallEnable] = useState(true)
  const [installStart, setInstallStart] = useState(true)
  const [installBusy, setInstallBusy] = useState(false)
  const [installWarnings, setInstallWarnings] = useState<string[]>([])
  const [installError, setInstallError] = useState<string | null>(null)
  const [lingerCopied, setLingerCopied] = useState(false)
  const [uninstallOpen, setUninstallOpen] = useState(false)
  /** 「已复制」1.5s 后恢复按钮文案 */
  const copyTimerRef = useRef<number | null>(null)

  // 页面卸载时停掉计时器，避免 setState 落到已卸载的组件上
  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current)
      }
    }
  }, [])

  const service = systemStatus?.service
  // 本地运行不需要 unit：状态 pill 只看 TCP 探测结果，不再用 installed 推「未安装」。
  const serviceState = service?.state
  const serviceRunning = serviceState === 'running'
  const statusKind: StatusKind =
    systemStatus === null
      ? 'stopped'
      : serviceState === 'running'
        ? 'running'
        : serviceState === 'stopped'
          ? 'stopped'
          : 'error'
  const statusLabel = serviceStateLabel(serviceState, {
    loading: statusState.loading,
    error: statusError !== null,
  })
  // 字段缺席只可能是旧后端：按「已安装、平台支持」降级，避免把老数据当成未安装。
  const supported = service?.supported !== false
  const installed = service?.installed !== false
  // 状态还没回来时不知道 unit 装没装，不能先给「安装」或「重新安装」。
  const ready = systemStatus !== null
  // 「管理方式」一行回答谁在托管；补充说明也放这一行，不再单起一段。
  const modeHint =
    statusError !== null
      ? '无法读取服务状态'
      : systemStatus === null
        ? '正在读取服务状态…'
        : !supported
          ? '当前平台没有 systemd，无法安装'
          : installed
            ? ''
            : '不装服务也能用，安装后开机自启'
  const modeWarn = statusError !== null || (systemStatus !== null && !supported)
  const installLabel = installed ? '重新安装' : '安装为系统服务'
  const busy = uninstallBusy || installBusy

  // system.status 里没有用户名；拿不到就写 <user>，不猜当前登录账户。
  const lingerEnabled = service?.linger === true
  const lingerCommand = lingerEnabled
    ? 'loginctl disable-linger <user>'
    : 'loginctl enable-linger <user>'
  const installPrimaryLabel = installBusy
    ? installWasInstalled
      ? '更新中…'
      : '安装中…'
    : installWasInstalled
      ? '更新'
      : '安装'
  const installStartLabel =
    installWasInstalled && installWasRunning ? '更新后重启服务' : '安装后立即启动'
  // 安装完成且有 warning 时只留「关闭」，防止同一份结果被再点一次重复安装；
  // 出错时主按钮仍保留，让用户能原地重试。
  const installFinishedWithWarnings = installWarnings.length > 0 && installError === null

  function openInstallDialog() {
    if (busy || !ready || !supported) {
      return
    }
    // 每次打开都回到契约默认值：开机自启与安装后启动都默认开
    setInstallWasInstalled(installed)
    setInstallWasRunning(serviceRunning)
    setInstallEnable(true)
    setInstallStart(true)
    setInstallWarnings([])
    setInstallError(null)
    setLingerCopied(false)
    setInstallOpen(true)
  }

  function closeInstallDialog() {
    if (installBusy) {
      return
    }
    setInstallOpen(false)
  }

  async function copyLingerCommand() {
    const copied = await writeClipboard(lingerCommand)
    if (!copied) {
      showToast('error', '复制失败，请手动选择命令')
      return
    }
    setLingerCopied(true)
    if (copyTimerRef.current !== null) {
      window.clearTimeout(copyTimerRef.current)
    }
    copyTimerRef.current = window.setTimeout(() => {
      copyTimerRef.current = null
      setLingerCopied(false)
    }, 1500)
  }

  /**
   * service.start 返回 starting 时端口/单元还没就绪；设置页没有服务页那套轮询，
   * 这里等一次探测落位再收尾，免得状态卡停在「状态未知」。
   */
  async function waitForServiceSettled(): Promise<void> {
    for (let attempt = 0; attempt < 15; attempt += 1) {
      await new Promise((resolve) => window.setTimeout(resolve, 700))
      try {
        const next = await host.request('system.status')
        if (next.service.state === 'running' || next.service.state === 'stopped') {
          return
        }
      } catch {
        // 读失败交给随后的 reloadStatus 展示错误，安装本身已经成功
        return
      }
    }
  }

  async function handleInstall() {
    if (installBusy || !ready || !supported) {
      return
    }
    if (!writeGate.tryAcquire()) {
      return
    }
    setInstallBusy(true)
    setInstallError(null)
    setInstallWarnings([])
    try {
      const result = await host.request('service.install', {
        force: installed,
        enable: installEnable,
      })
      const warnings = result.warnings ?? []
      setInstallWarnings(warnings)

      if (installStart) {
        // 正在运行时先停再起：安装 unit 后若仍留着本地子进程，service.start 会直接复用
        // 旧进程而不会切到 systemd；停止后再启动才会走新 unit。
        if (serviceRunning) {
          await host.request('service.stop')
        }
        const started = await host.request('service.start')
        if (started.state === 'starting') {
          await waitForServiceSettled()
        }
      }

      // 有 warning 时对话框留着，让用户看完 linger 说明再手动关闭；成功本身照样给 Toast。
      showToast('success', installed ? '服务已更新' : '服务已安装')
      if (warnings.length === 0) {
        setInstallOpen(false)
      }
    } catch (failure) {
      setInstallError(serviceFailureText(normalizeHostError(failure)))
    } finally {
      statusState.reload()
      writeGate.release()
      setInstallBusy(false)
    }
  }

  function openUninstallDialog() {
    setUninstallOpen(true)
  }

  function closeUninstallDialog() {
    if (uninstallBusy) {
      return
    }
    setUninstallOpen(false)
  }

  async function handleUninstall() {
    if (uninstallBusy || !ready) {
      return
    }
    if (!writeGate.tryAcquire()) {
      return
    }
    setUninstallBusy(true)
    try {
      await host.request('service.uninstall')
      setUninstallOpen(false)
      statusState.reload()
      showToast('success', '服务已卸载')
    } catch (failure) {
      showToast('error', serviceFailureText(normalizeHostError(failure)))
    } finally {
      writeGate.release()
      setUninstallBusy(false)
    }
  }

  return {
    view: {
      status: statusKind,
      statusLabel,
      modeLabel: serviceModeLabel(service?.mode, serviceState),
      modeHint,
      modeWarn,
      supported,
      installed,
      ready,
      installLabel,
      uninstallBusy,
    },
    install: {
      open: installOpen,
      wasInstalled: installWasInstalled,
      wasRunning: installWasRunning,
      enable: installEnable,
      start: installStart,
      busy: installBusy,
      warnings: installWarnings,
      error: installError,
      primaryLabel: installPrimaryLabel,
      startLabel: installStartLabel,
      finishedWithWarnings: installFinishedWithWarnings,
      setEnable: setInstallEnable,
      setStart: setInstallStart,
      openDialog: openInstallDialog,
      close: closeInstallDialog,
      submit: handleInstall,
    },
    linger: {
      enabled: lingerEnabled,
      command: lingerCommand,
      copied: lingerCopied,
      copy: copyLingerCommand,
    },
    uninstall: {
      open: uninstallOpen,
      busy: uninstallBusy,
      openDialog: openUninstallDialog,
      close: closeUninstallDialog,
      confirm: handleUninstall,
    },
    meta: {
      version: systemStatus?.version,
      dataDir: systemStatus?.dataDir,
      listen: service?.listen,
    },
    busy,
  }
}
