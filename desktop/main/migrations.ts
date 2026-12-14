/* oxlint-disable no-console */
import fs from 'node:fs'
import path from 'node:path'

/**
 * 兼容性迁移集中在这里：只处理旧版本留下的路径/数据，不参与正常业务逻辑。
 *
 * 约定（以后新增兼容代码照此办理）：
 * - 一个迁移一个函数，输入输出显式；主流程只决定「要不要调用」，不内联条件；
 * - 必须幂等，失败不动源数据；能 rename 就不 copy；
 * - 迁移条件全部在函数内部校验，调用方只根据返回值决定回退。
 */

/**
 * 旧版本把 Chromium 的缓存、存储、词典、崩溃转储全放进 userData，
 * 也就是 `~/.config/chat-deepseek`（Windows 是 `%APPDATA%`）。它们都能重新生成，
 * 没理由占配置目录；这里列全一次，启动时把旧目录里的残留清掉。
 */
const LEGACY_CACHE_ENTRIES = [
  'Cache',
  'Code Cache',
  'GPUCache',
  'GPUPersistentCache',
  'DawnGraphiteCache',
  'DawnWebGPUCache',
  'Dictionaries',
  'Shared Dictionary',
  'Local Storage',
  'Session Storage',
  'Extension State',
  'blob_storage',
  'Crashpad',
  'Preferences',
  'Local State',
  'Network Persistent State',
  'Trust Tokens',
  'Trust Tokens-journal',
  'DIPS',
  'declarative_performance_observer.db',
  'declarative_performance_observer.db-journal',
]

/**
 * 清掉旧配置目录里的 Chromium 缓存残留；只删白名单，不碰 desktop.json / 数据目录。
 * 何时可删：确认不再有从旧版升级的用户后，连同白名单一起删。
 */
export function cleanLegacyCaches(configDir: string): void {
  for (const entry of LEGACY_CACHE_ENTRIES) {
    const target = path.join(configDir, entry)
    if (!fs.existsSync(target)) {
      continue
    }
    try {
      fs.rmSync(target, { recursive: true, force: true })
    } catch (error) {
      console.warn(`[migrations] 旧缓存清理失败 ${target}：${String(error)}`)
    }
  }
}

/**
 * getPath('userData') 取配置目录时会把它建出来；运行期状态改到缓存后，这个目录
 * 只有保存 desktop.json 时才有意义。空目录（含旧版本留下的）在进程退出时删掉，
 * 运行期间不删，避免和设置写入竞争；有 desktop.json 或任何未知文件就一律不动。
 * 何时可删：确认不再需要为 getPath 的建目录副作用擦屁股后。
 */
export function removeEmptyConfigDir(configDir: string): void {
  try {
    fs.rmdirSync(configDir)
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code
    if (code === 'ENOENT' || code === 'ENOTEMPTY') {
      return
    }
    console.warn(`[migrations] 空配置目录清理失败 ${configDir}：${String(error)}`)
  }
}

/** 旧版默认数据目录：`<configDir>/data`（Linux 上是 ~/.config/chat-deepseek/data） */
export function legacyDataDir(configDir: string): string {
  return path.join(configDir, 'data')
}

export interface DataDirMigration {
  /** 旧版默认数据目录：`<configDir>/data` */
  legacy: string
  /** 新版默认数据目录：Linux XDG data / Windows LOCALAPPDATA / macOS 同 legacy */
  target: string
  configDir: string
  platform: NodeJS.Platform
  env: NodeJS.ProcessEnv
}

export interface LegacyDataDirResult {
  /** 迁移后实际使用的目录：target 或回退的 legacy */
  current: string
  /** 是否发生了 rename */
  migrated: boolean
}

/**
 * 解析旧默认数据目录：能安全搬就搬到 target，否则回退 legacy。
 * macOS 的 target 与 legacy 相同，直接返回 target；两边都在时不动任何一边。
 * 何时可删：确认没有用户还停留在旧默认目录（通常两个大版本之后），
 * 连同 `legacyDataDir` 与 `paths.ts` 里的平台分支一起删。
 */
export function migrateLegacyDataDir(input: DataDirMigration): LegacyDataDirResult {
  const { legacy, target } = input
  if (target === legacy) {
    return { current: target, migrated: false }
  }

  const targetExists = fs.existsSync(target)
  const legacyExists = fs.existsSync(legacy)
  if (targetExists) {
    if (legacyExists) {
      // 两边都在时以默认目标为准，旧目录留给用户自己确认
      console.warn(`[migrations] 新旧数据目录同时存在，继续使用 ${target}；旧目录 ${legacy} 未改动`)
    }
    return { current: target, migrated: false }
  }
  if (!legacyExists) {
    return { current: target, migrated: false }
  }

  if (!canMigrate(input)) {
    console.warn(`[migrations] 保留旧数据目录 ${legacy}（未自动迁移）`)
    return { current: legacy, migrated: false }
  }
  try {
    fs.renameSync(legacy, target)
    console.log(`[migrations] 数据目录已迁移 ${legacy} -> ${target}`)
    return { current: target, migrated: true }
  } catch (error) {
    console.warn(`[migrations] 数据目录迁移失败 ${legacy} -> ${target}：${String(error)}`)
    return { current: legacy, migrated: false }
  }
}

function canMigrate({ legacy, target, configDir, platform, env }: DataDirMigration): boolean {
  try {
    // 目标落在旧目录内部时 rename 必然失败，直接按「不迁移」处理
    if (target === legacy || target.startsWith(`${legacy}${path.sep}`)) {
      return false
    }
    // 符号链接、bind mount 都不按普通目录搬
    if (fs.lstatSync(legacy).isSymbolicLink()) {
      return false
    }
    // -wal/-shm 还在说明数据库可能被占用；此时搬目录会让 WAL 和 DB 分家
    if (
      fs.existsSync(path.join(legacy, 'chat.db-wal')) ||
      fs.existsSync(path.join(legacy, 'chat.db-shm'))
    ) {
      return false
    }
    // systemd unit 的 ExecStart 写死了旧 --data-dir，自动搬会让桌面端和 unit 指向两个目录
    if (platform === 'linux' && unitInstalled(configDir, env)) {
      return false
    }
    const parent = path.dirname(target)
    fs.mkdirSync(parent, { recursive: true })
    if (fs.statSync(legacy).dev !== fs.statSync(parent).dev) {
      return false
    }
    return true
  } catch (error) {
    console.warn(`[migrations] 数据目录迁移预检失败：${String(error)}`)
    return false
  }
}

/** 用户级/系统级 unit 任一存在就不自动迁移；路径规则与 Go 侧 service install 一致 */
function unitInstalled(configDir: string, env: NodeJS.ProcessEnv): boolean {
  const configHome = env.XDG_CONFIG_HOME
  const configBase =
    configHome && path.isAbsolute(configHome) ? configHome : path.dirname(configDir)
  const userUnit = path.join(configBase, 'systemd', 'user', 'chat-deepseek.service')
  return fs.existsSync(userUnit) || fs.existsSync('/etc/systemd/system/chat-deepseek.service')
}
