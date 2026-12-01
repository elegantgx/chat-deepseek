#!/usr/bin/env node
/**
 * 从 Web 端的 `src/i18n/zh.ts`、`en.ts` 生成 Android 字符串资源。
 *
 * 产物（**不要手改，改文案请改 src/i18n**）：
 *   - android/app/src/main/res/values/strings_web.xml     英文（en.ts）
 *   - android/app/src/main/res/values-zh/strings_web.xml  中文（zh.ts）
 *
 * 这里**不自己写 TS 解析器，也不用正则抠字符串**：Node 22.12+ 自带 TypeScript 类型剥离，
 * 直接 `import()` 这两个模块拿到的就是真实的导出对象——`as const` / `satisfies` 都是可剥离语法。
 * 仓库里的 TypeScript 7 是 Go 原生编译器，没有 JS AST API；用运行时求值比另造一个解析器更可靠，
 * 也不会和 `pnpm type` 的判定走岔。
 *
 * 约定：
 *   - key 转 snake_case（`apiKeySaved` → `api_key_saved`），转换后重名直接失败；
 *   - zh / en 的 key 集合必须完全一致，否则失败；
 *   - `{name}` 占位符原样保留，所有 string 标 `formatted="false"`（Kotlin 侧用 formatTemplate 替换，
 *     不走 Android 的 `%s` 格式化）；
 *   - XML 正确转义 `& < > ' "`、换行与首尾空格（整串用双引号包裹，换行写 `\n`）。
 *
 * 生成的文件与手写的 `values/strings_android.xml`、`values-zh/strings_android.xml`
 * （Android 独有文案）共享同一个 `R.string` 命名空间，重名会让 AAPT 合并失败，
 * 所以这里提前查一遍并给出明确的错误。
 *
 * Node 版本：22.12 起需要显式开 `--experimental-strip-types`；22.18 / 24 起默认开启。
 * Gradle 的 `genAndroidStrings` 任务已经带了这个参数，手动运行时用：
 *   node --experimental-strip-types tools/gen-android-strings.mjs
 */

import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const SCRIPT_DIR = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(SCRIPT_DIR, '..')
const RES_DIR = resolve(REPO_ROOT, 'android/app/src/main/res')
const ZH_TS = resolve(REPO_ROOT, 'src/i18n/zh.ts')
const EN_TS = resolve(REPO_ROOT, 'src/i18n/en.ts')
const GENERATED = [
  { path: resolve(RES_DIR, 'values/strings_web.xml'), language: 'en', source: 'en.ts', module: 'en' },
  { path: resolve(RES_DIR, 'values-zh/strings_web.xml'), language: 'zh', source: 'zh.ts', module: 'zh' },
]
const MANUAL_FILES = [
  resolve(RES_DIR, 'values/strings.xml'),
  resolve(RES_DIR, 'values/strings_android.xml'),
  resolve(RES_DIR, 'values-zh/strings_android.xml'),
]

/**
 * 不参与生成的 Web key：Android 侧由手写资源覆盖，且语义不同。
 *
 * `appName`（Web 的浮层标题）是 "Deepseek"；Android 的 `app_name` 是启动器里的
 * "chat-deepseek"，留在 `values/strings.xml` 里更合适（产品文档 §9 明确说了不重复定义）。
 * 其余 key 一律生成——想跳过某个 key 必须在这里写清楚理由，不允许静默丢。
 */
const MANUAL_OVERRIDE_KEYS = new Map([
  ['appName', 'app_name（App 名）由 values/strings.xml 手写，Web 的 appName 是 "Deepseek"'],
])

function fail(message) {
  console.error(`[gen-android-strings] ${message}`)
  process.exit(1)
}

async function importTypeScript(path) {
  try {
    return await import(pathToFileURL(path).href)
  } catch (error) {
    if (error?.code === 'ERR_UNKNOWN_FILE_EXTENSION') {
      fail(
        `当前 Node（${process.version}）不能直接 import .ts。` +
          '请升级到 Node 22.18+/24，或在命令里加 --experimental-strip-types。',
      )
    }
    throw error
  }
}

/** camelCase（以及带连续数字后缀的 key）转 snake_case：`apiKeySaved` → `api_key_saved`。 */
function toSnakeCase(key) {
  return key
    .replace(/([A-Z]+)([A-Z][a-z])/g, '$1_$2')
    .replace(/([a-z0-9])([A-Z])/g, '$1_$2')
    .toLowerCase()
}

/**
 * 生成 Android string 标签的文本内容。
 *
 * Android 的资源字符串：XML 实体先解一遍，再由 aapt 处理 `\n` 这类转义；整串用双引号包住
 * 可以保住首尾空格与连续空格。引号串里 `\` 与 `"` 必须转义，单引号也转义（aapt 见到 `\'` 没问题）。
 * 以 `@` / `?` 开头的字面量会被当成资源引用，这里补一个 `\` 兜底。
 */
function xmlStringValue(value) {
  let escaped = value
    .replace(/\\/g, '\\\\')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '\\"')
    .replace(/'/g, "\\'")
    .replace(/\r\n/g, '\n')
    .replace(/\r/g, '\n')
    .replace(/\n/g, '\\n')
    .replace(/\t/g, '\\t')
  if (escaped.startsWith('@') || escaped.startsWith('?')) {
    escaped = '\\' + escaped
  }
  return `"${escaped}"`
}

/** 读出手写 XML 里已定义的资源名，只为提前发现与生成资源的重名。 */
function readResourceNames(path) {
  if (!existsSync(path)) {
    return []
  }
  const text = readFileSync(path, 'utf8')
  return [...text.matchAll(/\bname="([A-Za-z0-9_]+)"/g)].map((match) => match[1])
}

function buildMessages(messages, language, source) {
  const names = new Map()
  for (const key of Object.keys(messages)) {
    if (MANUAL_OVERRIDE_KEYS.has(key)) {
      continue
    }
    const name = toSnakeCase(key)
    const previous = names.get(name)
    if (previous !== undefined) {
      fail(`key 转 snake_case 后重名：${previous} 与 ${key} 都变成 ${name}`)
    }
    names.set(name, key)
  }

  const lines = [...names.entries()]
    .sort(([left], [right]) => left.localeCompare(right))
    .map(([name, key]) => {
      const value = messages[key]
      if (typeof value !== 'string') {
        fail(`${source} 里的 ${key} 不是字符串（${typeof value}）`)
      }
      return `    <string name="${name}" formatted="false">${xmlStringValue(value)}</string>`
    })

  const header = [
    '<?xml version="1.0" encoding="utf-8"?>',
    '<!-- DO NOT EDIT：此文件由 tools/gen-android-strings.mjs 自动生成。',
    `     来源：src/i18n/${source}；改文案请改 src/i18n，然后重新运行生成器`,
    '     （Gradle 的 genAndroidStrings 任务会自动跑；Node 22.12 需手动开启类型剥离开关）。',
    `     语言：${language}；生成时间不写进文件，保证内容只随文案变化。`,
    '     注意：XML 注释里不能出现连续两个短横线，所以这里不写完整的命令行。 -->',
    '<resources>',
  ]
  return [...header, ...lines, '</resources>', ''].join('\n')
}

async function main() {
  const [zhModule, enModule] = await Promise.all([importTypeScript(ZH_TS), importTypeScript(EN_TS)])
  const zh = zhModule.zh
  const en = enModule.en
  if (!zh || typeof zh !== 'object' || !en || typeof en !== 'object') {
    fail('src/i18n/zh.ts、en.ts 必须导出 `zh` / `en` 对象')
  }

  const zhKeys = new Set(Object.keys(zh))
  const enKeys = new Set(Object.keys(en))
  const onlyZh = [...zhKeys].filter((key) => !enKeys.has(key))
  const onlyEn = [...enKeys].filter((key) => !zhKeys.has(key))
  if (onlyZh.length > 0 || onlyEn.length > 0) {
    fail(
      'zh / en 的 key 集合不一致：' +
        (onlyZh.length > 0 ? `仅 zh 有 ${onlyZh.join(', ')}；` : '') +
        (onlyEn.length > 0 ? `仅 en 有 ${onlyEn.join(', ')}` : ''),
    )
  }

  // 手写资源与生成资源共用一个 R.string 命名空间：重名让构建失败在别处，不如这里先说清楚。
  // values/ 与 values-zh/ 是同一批 key 的两份翻译，不是重名；只在同一个资源目录内查重。
  const manualNames = new Map()
  const manualZhNames = new Map()
  for (const path of MANUAL_FILES) {
    const target = path.includes(`${'values-zh'}/`) ? manualZhNames : manualNames
    for (const name of readResourceNames(path)) {
      if (target.has(name)) {
        fail(`手写资源 ${name} 定义了两遍（${target.get(name)} 与 ${path}）`)
      }
      target.set(name, path)
    }
  }

  // 手写的 Android 独有文案不在生成流程里，但 zh / en 两侧必须一一对应：
  // 少一条就会在英文界面掉回默认资源（或反过来），构建本身不会报错。
  const androidEn = new Set(readResourceNames(resolve(RES_DIR, 'values/strings_android.xml')))
  const androidZh = new Set(readResourceNames(resolve(RES_DIR, 'values-zh/strings_android.xml')))
  const androidOnlyEn = [...androidEn].filter((name) => !androidZh.has(name))
  const androidOnlyZh = [...androidZh].filter((name) => !androidEn.has(name))
  if (androidOnlyEn.length > 0 || androidOnlyZh.length > 0) {
    fail(
      '手写 strings_android.xml 的 zh / en key 不一致：' +
        (androidOnlyEn.length > 0 ? `仅 values 有 ${androidOnlyEn.join(', ')}；` : '') +
        (androidOnlyZh.length > 0 ? `仅 values-zh 有 ${androidOnlyZh.join(', ')}` : ''),
    )
  }
  const generatedNames = new Map()
  for (const key of zhKeys) {
    if (MANUAL_OVERRIDE_KEYS.has(key)) {
      // 写了覆盖却没手写对应资源 = 这条文案在 Android 上凭空消失，这里直接拦下。
      const overrideName = toSnakeCase(key)
      if (!manualNames.has(overrideName)) {
        fail(`MANUAL_OVERRIDE_KEYS 里的 ${key} 要求手写 ${overrideName}，但手写资源里没有`)
      }
      continue
    }
    const name = toSnakeCase(key)
    const manual = manualNames.get(name) ?? manualZhNames.get(name)
    if (manual !== undefined) {
      fail(`生成的资源名 ${name}（来自 ${key}）与手写资源重名：${manual}`)
    }
    generatedNames.set(name, key)
  }

  for (const target of GENERATED) {
    const messages = target.module === 'zh' ? zh : en
    const xml = buildMessages(messages, target.language, target.source)
    mkdirSync(dirname(target.path), { recursive: true })
    writeFileSync(target.path, xml, 'utf8')
    const generatedCount = enKeys.size - MANUAL_OVERRIDE_KEYS.size
    console.log(
      `[gen-android-strings] ${target.language}: ${generatedCount} 条 -> ` +
        target.path.slice(REPO_ROOT.length + 1),
    )
  }
}

await main()
