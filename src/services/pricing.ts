import { create } from 'zustand'
import { getPricing, type ModelPricing, type PricingSnapshot } from './api/pricing.js'
import type {
  AssistantMessage,
  PriceTier,
  Session,
  UsageCost,
  UsageCostLineKind,
} from './chat/types.js'

type PricingState = {
  snapshot: PricingSnapshot | null
  loading: boolean
  error: boolean
  load: () => Promise<void>
}

/**
 * 价目快照在应用启动时加载一次并留在内存；新回合结束时用它算一次费用写进消息。
 * 加载失败不阻塞聊天，算不出费用的新消息就留空，展示旧消息时也不会补算。
 */
export const usePricing = create<PricingState>((set, get) => ({
  snapshot: null,
  loading: false,
  error: false,
  load: async () => {
    if (get().loading || get().snapshot) {
      return
    }
    set({ loading: true, error: false })
    try {
      const snapshot = await getPricing()
      set({ snapshot, loading: false })
    } catch {
      set({ loading: false, error: true })
    }
  },
}))

export const loadPricing = () => usePricing.getState().load()

const WEEKDAYS = ['sun', 'mon', 'tue', 'wed', 'thu', 'fri', 'sat'] as const

const formatters = new Map<string, Intl.DateTimeFormat>()

const getFormatter = (timeZone: string): Intl.DateTimeFormat => {
  const cached = formatters.get(timeZone)
  if (cached) {
    return cached
  }
  const formatter = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
  formatters.set(timeZone, formatter)
  return formatter
}

const clockMinutes = (value: string): number | null => {
  const [hour, minute] = value.split(':').map(Number)
  if (!Number.isInteger(hour) || !Number.isInteger(minute)) {
    return null
  }
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
    return null
  }
  return hour * 60 + minute
}

const isPeak = (snapshot: PricingSnapshot, at: number): boolean => {
  const { peakHours } = snapshot
  let parts: Intl.DateTimeFormatPart[]
  try {
    parts = getFormatter(peakHours.timeZone).formatToParts(new Date(at))
  } catch {
    return false
  }
  const part = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((item) => item.type === type)?.value ?? ''
  const year = Number(part('year'))
  const month = Number(part('month'))
  const day = Number(part('day'))
  const hour = Number(part('hour'))
  const minute = Number(part('minute'))
  if (![year, month, day, hour, minute].every(Number.isInteger)) {
    return false
  }
  const date = `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`
  if (peakHours.holidays.includes(date)) {
    return false
  }
  const weekday = WEEKDAYS[new Date(Date.UTC(year, month - 1, day)).getUTCDay()]
  if (!peakHours.days.includes(weekday)) {
    return false
  }
  const minutes = hour * 60 + minute
  return peakHours.windows.some((window) => {
    const start = clockMinutes(window.start)
    const end = clockMinutes(window.end)
    return start !== null && end !== null && minutes >= start && minutes < end
  })
}

const resolveModel = (
  snapshot: PricingSnapshot,
  model: string | null | undefined
): ModelPricing | null => {
  if (!model) {
    return null
  }
  const direct = snapshot.models[model]
  if (direct) {
    return direct
  }
  for (const entry of Object.values(snapshot.models)) {
    if (entry.aliases.includes(model)) {
      return entry
    }
  }
  return null
}

const computeCost = (
  snapshot: PricingSnapshot,
  model: ModelPricing,
  message: AssistantMessage
): UsageCost | null => {
  const usage = message.usage
  if (!usage) {
    return null
  }
  const tier: PriceTier = isPeak(snapshot, message.createdAt) ? 'peak' : 'offPeak'
  const rates = model.rates[tier]
  const rawLines: { kind: UsageCostLineKind; tokens: number; unitPrice: number }[] = [
    { kind: 'cacheMiss', tokens: usage.input_tokens, unitPrice: rates.cacheMiss },
    { kind: 'cacheHit', tokens: usage.cache_read_input_tokens, unitPrice: rates.cacheHit },
    { kind: 'output', tokens: usage.output_tokens, unitPrice: rates.output },
  ]
  const lines = rawLines.map((line) => ({
    ...line,
    amount: (line.tokens * line.unitPrice) / snapshot.pricePerTokens,
  }))
  const amount = lines.reduce((total, line) => total + line.amount, 0)
  const contextTokens =
    usage.input_tokens +
    usage.cache_creation_input_tokens +
    usage.cache_read_input_tokens +
    usage.output_tokens
  const contextPercent = Math.max(
    0,
    Math.min(100, Math.floor((contextTokens / model.contextWindow) * 100))
  )
  return { tier, lines, amount, contextPercent }
}

/** 只在新回合结束时计算一次最近一次请求的费用；模型或用量不可用时返回 null。 */
export const getUsageCost = (
  snapshot: PricingSnapshot,
  message: AssistantMessage
): UsageCost | null => {
  const model = resolveModel(snapshot, message.model)
  return model ? computeCost(snapshot, model, message) : null
}

/**
 * 会话累计只汇总已经存下来的每轮费用；`cost` 字段是否存在就是标记。
 * 任一回答版本缺费用就返回 null（留空），所以旧消息不会被误算进累计。
 */
export const getStoredSessionCost = (session: Session): number | null => {
  let total = 0
  let found = false
  for (const message of session.messages) {
    if (message.role !== 'assistant') {
      continue
    }
    if (!message.cost) {
      return null
    }
    total += message.cost.amount
    found = true
  }
  return found ? total : null
}
