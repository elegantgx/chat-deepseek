import { create } from 'zustand'
import type { UsageCost } from '../../services/chat/types.js'

/** 费用面板的数据在打开时一次性算好；流式更新不再订阅会话、不重算旧消息。 */
type UsageCostPanelState = {
  sessionId: string | null
  messageId: string | null
  /** 触发按钮本身，用于按它的位置居中浮层并在点外部时判断归属 */
  anchor: HTMLElement | null
  cost: UsageCost | null
  sessionCost: number | null
}

const EMPTY: UsageCostPanelState = {
  sessionId: null,
  messageId: null,
  anchor: null,
  cost: null,
  sessionCost: null,
}

export const useUsageCostPanel = create<UsageCostPanelState>(() => EMPTY)

export const openUsageCostPanel = (state: UsageCostPanelState) => useUsageCostPanel.setState(state)

export const closeUsageCostPanel = () => useUsageCostPanel.setState(EMPTY)
