/* oxlint-disable no-console */
import { spawn, type ChildProcess } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { app } from 'electron'
import type { HostErrorPayload } from '../ipc'
import { toHostError } from './errors'

/** 单条请求的兜底超时；Go 侧卡住时渲染层不能永久 pending */
const REQUEST_TIMEOUT_MS = 10_000

type PendingRequest = {
  resolve: (value: unknown) => void
  reject: (reason: HostErrorPayload) => void
  timer: NodeJS.Timeout
}

/** 只声明用得到的字段；协议其余部分不解析，透传给渲染层 */
type RpcMessage = {
  id?: unknown
  method?: unknown
  params?: unknown
  result?: unknown
  error?: unknown
}

/**
 * 解析要 spawn 的 Go 二进制：
 * - 打包态只认 resources/bin（electron-builder 的 extraResources 落地位置），
 *   不受 CHAT_DEEPSEEK_BIN / cwd 影响：安装版不应该被用户环境变量指到任意路径；
 * - 开发态保持原有 env → 仓库根目录的逻辑，源码目录里直接跑 Electron 仍可用。
 */
function resolveBackendBinary(): string {
  if (app.isPackaged) {
    const name = process.platform === 'win32' ? 'chat-deepseek.exe' : 'chat-deepseek'
    return path.join(process.resourcesPath, 'bin', name)
  }
  return process.env.CHAT_DEEPSEEK_BIN || path.join(process.cwd(), 'chat-deepseek')
}

/**
 * 打包漏带二进制属于构建错误。提前给出可读原因，让 ipc 请求返回 backend_unavailable，
 * 而不是等 spawn 到 ENOENT 才暴露（窗口仍正常显示，用户至少能看到设置页与错误）。
 */
function packagedBinaryMissingReason(binary: string): string | null {
  if (!app.isPackaged || fs.existsSync(binary)) {
    return null
  }
  return `打包内缺少后端二进制：${binary}（resources/bin 未随包分发，请检查 electron-builder 的 extraResources）`
}

/**
 * 与 Go 后端的 NDJSON / JSON-RPC 2.0 通道。
 * 桌面端不实现业务：这里只负责转发、按 id 配对、超时兜底，以及进程生命周期。
 */
export class BackendProcess {
  private child: ChildProcess | null = null
  private readonly pending = new Map<number, PendingRequest>()
  private nextId = 1
  /** stdout 是流，一条 JSON 可能被拆成多段，必须自己攒行 */
  private stdoutBuffer = ''
  private stopping = false
  private readonly binary = resolveBackendBinary()
  private readonly missingReason = packagedBinaryMissingReason(this.binary)
  private unavailableReason = this.missingReason ?? '后端尚未启动'

  constructor(
    private readonly notify: (method: string, params: unknown) => void,
    private readonly dataDir: string
  ) {}

  start(): void {
    if (this.missingReason) {
      // 不 spawn 不存在的路径：直接记录原因并让后续请求带可操作说明失败
      this.markUnavailable(this.missingReason)
      return
    }
    // Go 侧还没实现 ipc 子命令时，这里会拿到用法错误并退出；不能因此崩掉窗口
    const child = spawn(this.binary, ['ipc', '--data-dir', this.dataDir], {
      stdio: ['pipe', 'pipe', 'pipe'],
    })
    this.child = child

    child.stdout?.setEncoding('utf8')
    child.stdout?.on('data', (chunk: string) => this.consumeStdout(chunk))
    child.stderr?.setEncoding('utf8')
    child.stderr?.on('data', (chunk: string) => this.forwardStderr(chunk))

    // ENOENT 之类是异步 error 事件，不监听会变成未捕获异常直接杀进程
    child.on('error', (error) => {
      this.child = null
      this.failAll({ code: 'backend_unavailable', message: `无法启动后端：${error.message}` })
      this.markUnavailable(`无法启动后端 ${this.binary}：${error.message}`)
    })

    child.on('spawn', () => {
      this.unavailableReason = '后端尚未响应'
      console.log(
        `[backend] 已启动 ${this.binary} ipc (pid=${child.pid ?? 'unknown'}，数据目录 ${this.dataDir})`
      )
      this.notify('event.backend.state', { available: true, binary: this.binary })
    })

    child.on('exit', (code, signal) => {
      this.child = null
      const detail = `code=${code ?? 'null'} signal=${signal ?? 'null'}`
      this.failAll({ code: 'backend_exited', message: `后端进程已退出（${detail}）` })
      // 主动退出（应用关闭）不算异常，不必再广播
      if (!this.stopping) {
        this.markUnavailable(`后端进程已退出（${detail}）`)
      }
    })
  }

  /** 转发一次请求；任何失败都以 HostErrorPayload reject，绝不让调用方永久挂起 */
  async request(method: string, params?: unknown): Promise<unknown> {
    const stdin = this.child?.stdin
    if (!stdin || !stdin.writable) {
      const failure: HostErrorPayload = {
        code: 'backend_unavailable',
        message: this.unavailableReason,
      }
      throw failure
    }

    const id = this.nextId++
    return await new Promise<unknown>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id)
        const failure: HostErrorPayload = {
          code: 'timeout',
          message: `请求 ${method} 超过 ${REQUEST_TIMEOUT_MS}ms 未响应`,
        }
        reject(failure)
      }, REQUEST_TIMEOUT_MS)
      this.pending.set(id, { resolve, reject, timer })

      const line = `${JSON.stringify({ jsonrpc: '2.0', id, method, params: params ?? {} })}\n`
      const failWrite = (message: string): void => {
        this.settle(id, { code: 'backend_unavailable', message })
      }
      try {
        stdin.write(line, (error) => {
          if (error) {
            failWrite(`写入后端失败：${error.message}`)
          }
        })
      } catch (error) {
        failWrite(`写入后端失败：${error instanceof Error ? error.message : String(error)}`)
      }
    })
  }

  /** 应用退出时调用；先按协议 EOF，再用 SIGTERM 兜底，避免留下孤儿进程 */
  stop(): void {
    this.stopping = true
    const child = this.child
    this.child = null
    if (!child) {
      return
    }
    child.stdin?.end()
    if (child.exitCode !== null || child.signalCode !== null) {
      return
    }
    child.kill('SIGTERM')
  }

  private settle(id: number, failure: HostErrorPayload): void {
    const pending = this.pending.get(id)
    if (!pending) {
      return
    }
    clearTimeout(pending.timer)
    this.pending.delete(id)
    pending.reject(failure)
  }

  private failAll(failure: HostErrorPayload): void {
    for (const [id] of this.pending) {
      this.settle(id, failure)
    }
  }

  private markUnavailable(reason: string): void {
    this.unavailableReason = reason
    console.error(`[backend] ${reason}`)
    this.notify('event.backend.state', { available: false, reason })
  }

  /** 按行切分 stdout；不完整的尾巴留在 buffer 里等下一段 */
  private consumeStdout(chunk: string): void {
    this.stdoutBuffer += chunk
    let newline = this.stdoutBuffer.indexOf('\n')
    while (newline >= 0) {
      const line = this.stdoutBuffer.slice(0, newline).trim()
      this.stdoutBuffer = this.stdoutBuffer.slice(newline + 1)
      if (line !== '') {
        this.handleLine(line)
      }
      newline = this.stdoutBuffer.indexOf('\n')
    }
  }

  private handleLine(line: string): void {
    let message: RpcMessage
    try {
      message = JSON.parse(line) as RpcMessage
    } catch {
      console.error(`[backend] 收到非法 JSON：${line.slice(0, 200)}`)
      return
    }
    if (typeof message !== 'object' || message === null) {
      return
    }

    // 事件帧没有 id，只带 method
    if (typeof message.id !== 'number') {
      if (typeof message.method === 'string' && message.method !== '') {
        this.notify(message.method, message.params)
        return
      }
      console.error(`[backend] 无法匹配的报文：${line.slice(0, 200)}`)
      return
    }

    const pending = this.pending.get(message.id)
    if (!pending) {
      console.error(`[backend] 未知 id 的响应：${line.slice(0, 200)}`)
      return
    }
    clearTimeout(pending.timer)
    this.pending.delete(message.id)

    if (message.error !== undefined && message.error !== null) {
      pending.reject(toHostError(message.error))
      return
    }
    pending.resolve(message.result)
  }

  /** stderr 是排障主通道，不能丢：按行加前缀转到主进程 console */
  private forwardStderr(chunk: string): void {
    for (const line of chunk.split(/\r?\n/)) {
      if (line.trim() !== '') {
        console.error(`[backend] ${line}`)
      }
    }
  }
}
