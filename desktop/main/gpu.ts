/* oxlint-disable no-console */
import fs from 'node:fs'
import path from 'node:path'
import { app } from 'electron'
import { trace } from './trace'

// 不要在这里切 Ozone 平台：平台在 main.js 执行之前就选好了，appendSwitch 改不了
// 浏览器进程，只会把 --ozone-platform 传给 GPU 等子进程，形成「浏览器 Wayland +
// GPU 走 X11/GLX」的混合配置。Mesa iris 在这条路径上会 SIGSEGV（GPU 进程 exit=11），
// 而系统 Chrome 走纯 Wayland/EGL-GBM 没有问题。跟随 Electron 自己的选择。

/**
 * 软件合成的三条触发路径：没有 /dev/dri（容器、部分虚拟机）、上次 GPU 崩溃留下的
 * 标记、显式 --disable-gpu。Chromium 的 GPU 进程崩到第三次会直接
 * "GPU process isn't usable. Goodbye." 并 SIGTRAP，窗口根本出不来，所以先关掉它。
 * CHAT_DEEPSEEK_GPU=on 可以清掉标记、强制走硬件加速（排障用）。
 */
export function installGpuPolicy(runtimeDir: string): void {
  const forceGPU = process.env.CHAT_DEEPSEEK_GPU === 'on'
  const marker = path.join(runtimeDir, 'gpu-software')
  // 兜底重启的子进程会继承 CHAT_DEEPSEEK_GPU=on，但它自己带 --disable-gpu，
  // 这时候不能再把标记删掉，否则又会回到崩溃的硬件路径。
  if (forceGPU && !process.argv.includes('--disable-gpu')) {
    try {
      fs.rmSync(marker, { force: true })
    } catch {
      // 清不掉也不影响启动，最多还是走软件合成
    }
  }
  const noDri = process.platform === 'linux' && !fs.existsSync('/dev/dri')
  const softwareRendering =
    !forceGPU && (noDri || process.argv.includes('--disable-gpu') || fs.existsSync(marker))

  trace(
    'gpu-policy',
    `runtimeDir=${runtimeDir}`,
    `marker=${fs.existsSync(marker)}`,
    `noDri=${noDri}`,
    `argv=${process.argv.slice(1).join(' ')}`,
    `software=${softwareRendering}`
  )
  if (softwareRendering) {
    console.warn('[gpu] 改用软件合成')
    // 只调 disableHardwareAcceleration() 不够：GPU 进程仍会起来并 SIGSEGV，
    // 必须让 Chromium 根本不启动它。
    app.commandLine.appendSwitch('disable-gpu')
  }

  let fallbackTriggered = false
  app.on('child-process-gone', (_event, details) => {
    trace('child-process-gone', details.type, details.reason, `exit=${details.exitCode}`)
    if (details.type !== 'GPU' || softwareRendering || fallbackTriggered) {
      return
    }
    fallbackTriggered = true
    try {
      fs.mkdirSync(path.dirname(marker), { recursive: true })
      fs.writeFileSync(marker, `gpu crashed: ${details.reason}\n`, 'utf8')
    } catch (error) {
      // 标记写不进去时仍然尝试重启一次
      console.warn('[gpu] 写标记失败', error)
    }
    console.error(
      `[gpu] GPU 进程异常退出（${details.reason}）。已记录，下次启动改用软件渲染；请重新打开应用`
    )
    // 不做 app.relaunch()：兜底子进程会和正在退出的父进程抢单实例锁，抢到后若窗口没显示，
    // 就成了「活着但看不见」的进程，之后每次启动都被锁挡掉。让用户自己再启动一次更可控。
    app.quit()
  })
}
