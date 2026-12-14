import { ApiError, request } from './client.js'

/** 每百万 token 的人民币单价；字段与 `internal/pricing/snapshot.json` 一致。 */
export type TokenPrices = {
  cacheHit: number
  cacheMiss: number
  output: number
}

export type PeakWindow = {
  start: string
  end: string
}

export type PeakHours = {
  timeZone: string
  days: string[]
  windows: PeakWindow[]
  holidays: string[]
}

export type ModelPricing = {
  aliases: string[]
  contextWindow: number
  rates: {
    peak: TokenPrices
    offPeak: TokenPrices
  }
}

export type PricingSnapshot = {
  asOf: string
  currency: string
  pricePerTokens: number
  source: string
  peakHours: PeakHours
  models: Record<string, ModelPricing>
}

const isRecord = (value: unknown): value is Record<string, unknown> =>
  value !== null && typeof value === 'object' && !Array.isArray(value)

const isString = (value: unknown): value is string => typeof value === 'string'

const isNonNegativeNumber = (value: unknown): value is number =>
  typeof value === 'number' && Number.isFinite(value) && value >= 0

const isPositiveNumber = (value: unknown): value is number =>
  isNonNegativeNumber(value) && value > 0

const readStringArray = (value: unknown): string[] | null =>
  Array.isArray(value) && value.every(isString) ? value : null

const readTokenPrices = (value: unknown): TokenPrices | null => {
  if (!isRecord(value)) {
    return null
  }
  const { cacheHit, cacheMiss, output } = value
  if (
    !isNonNegativeNumber(cacheHit) ||
    !isNonNegativeNumber(cacheMiss) ||
    !isNonNegativeNumber(output)
  ) {
    return null
  }
  return { cacheHit, cacheMiss, output }
}

const readWindows = (value: unknown): PeakWindow[] | null => {
  if (!Array.isArray(value)) {
    return null
  }
  const windows: PeakWindow[] = []
  for (const item of value) {
    if (!isRecord(item) || !isString(item.start) || !isString(item.end)) {
      return null
    }
    windows.push({ start: item.start, end: item.end })
  }
  return windows
}

const readModel = (value: unknown): ModelPricing | null => {
  if (!isRecord(value) || !isRecord(value.rates)) {
    return null
  }
  const aliases = readStringArray(value.aliases)
  const peak = readTokenPrices(value.rates.peak)
  const offPeak = readTokenPrices(value.rates.offPeak)
  if (
    aliases === null ||
    !isPositiveNumber(value.contextWindow) ||
    peak === null ||
    offPeak === null
  ) {
    return null
  }
  return { aliases, contextWindow: value.contextWindow, rates: { peak, offPeak } }
}

const readSnapshot = (value: unknown): PricingSnapshot | null => {
  if (
    !isRecord(value) ||
    !isString(value.asOf) ||
    value.currency !== 'CNY' ||
    !isPositiveNumber(value.pricePerTokens) ||
    !isString(value.source) ||
    !isRecord(value.peakHours) ||
    !isRecord(value.models)
  ) {
    return null
  }
  const { timeZone, days, windows, holidays } = value.peakHours
  const readDays = readStringArray(days)
  const readWindowsList = readWindows(windows)
  const readHolidays = readStringArray(holidays)
  if (
    !isString(timeZone) ||
    readDays === null ||
    readWindowsList === null ||
    readHolidays === null
  ) {
    return null
  }
  const models: Record<string, ModelPricing> = {}
  for (const [id, modelValue] of Object.entries(value.models)) {
    const model = readModel(modelValue)
    if (model === null) {
      return null
    }
    models[id] = model
  }
  if (Object.keys(models).length === 0) {
    return null
  }
  return {
    asOf: value.asOf,
    currency: value.currency,
    pricePerTokens: value.pricePerTokens,
    source: value.source,
    peakHours: { timeZone, days: readDays, windows: readWindowsList, holidays: readHolidays },
    models,
  }
}

/** 读取服务端内嵌的价目快照；结构不对时按协议错误处理，避免把错误单价显示给用户。 */
export const getPricing = async (): Promise<PricingSnapshot> => {
  const response = await request('/api/v1/pricing', { method: 'GET' })
  let value: unknown
  try {
    value = await response.json()
  } catch {
    throw new ApiError('protocol', 'Pricing response is not valid JSON')
  }
  const snapshot = readSnapshot(value)
  if (snapshot === null) {
    throw new ApiError('protocol', 'Pricing response is invalid')
  }
  return snapshot
}
