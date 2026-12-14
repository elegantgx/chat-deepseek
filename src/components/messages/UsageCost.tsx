import { memo, useEffect, useMemo, type RefObject } from 'react'
import { createPortal } from 'react-dom'
import { useTranslate } from '../../i18n/index.js'
import { useChatStore } from '../../services/chat/store.js'
import type { AssistantMessage, UsageCost } from '../../services/chat/types.js'
import { getStoredSessionCost } from '../../services/pricing.js'
import { useAnchoredPosition, useDismiss } from '../base/anchored.js'
import { IconButton } from '../base/IconButton.js'
import { IconInfoOutline16, IconUsageOutline16 } from '../base/icons.js'
import {
  closeUsageCostPanel,
  openUsageCostPanel,
  useUsageCostPanel,
} from './usageCostPanelState.js'
import styles from './UsageCost.module.css'

const formatAmount = (amount: number) => amount.toFixed(6)

/**
 * 回答操作行的入口只负责打开面板。定位、会话订阅等重逻辑都在全局唯一的 Host 里，
 * 长会话中不会为每条消息各挂一套浮层 hook。
 */
export const UsageCostButton = memo(function UsageCostButton({
  sessionId,
  message,
  label,
}: {
  sessionId: string
  message: AssistantMessage
  label: string
}) {
  const cost = message.cost
  if (!cost) {
    return null
  }
  return (
    <IconButton
      icon={<IconUsageOutline16 />}
      tooltip={label}
      tooltipPlacement="bottom"
      aria-haspopup="dialog"
      onClick={(event) => {
        const current = useUsageCostPanel.getState()
        if (current.sessionId === sessionId && current.messageId === message.id) {
          closeUsageCostPanel()
          return
        }
        const session = useChatStore.getState().sessionCache[sessionId]
        openUsageCostPanel({
          sessionId,
          messageId: message.id,
          anchor: event.currentTarget,
          cost,
          sessionCost: session ? getStoredSessionCost(session) : null,
        })
      }}
    />
  )
})

/** 整个应用只挂一个费用浮层；内容在打开时定格，后续流式更新不再重算。 */
export const UsageCostPanelHost = memo(function UsageCostPanelHost() {
  const t = useTranslate()
  const sessionId = useUsageCostPanel((state) => state.sessionId)
  const anchor = useUsageCostPanel((state) => state.anchor)
  const cost = useUsageCostPanel((state) => state.cost)
  const sessionCost = useUsageCostPanel((state) => state.sessionCost)
  const activeId = useChatStore((state) => state.activeId)
  const open = cost !== null && anchor !== null && sessionId === activeId
  const { floatingRef, position } = useAnchoredPosition<HTMLElement, HTMLDivElement>(open, {
    anchorElement: anchor,
    side: 'bottom',
    align: 'center',
    offset: 6,
    maxHeight: 600,
    minSpace: 220,
  })
  const anchorRef = useMemo<RefObject<HTMLElement | null>>(() => ({ current: anchor }), [anchor])
  useDismiss(open, [anchorRef, floatingRef], closeUsageCostPanel)

  useEffect(() => {
    if (sessionId !== null && sessionId !== activeId) {
      closeUsageCostPanel()
    }
  }, [sessionId, activeId])

  if (!open || !cost) {
    return null
  }
  return createPortal(
    <div
      ref={floatingRef}
      role="dialog"
      aria-label={t('usageCostTitle')}
      className={styles.panel}
      style={position ?? { top: 0, left: 0, visibility: 'hidden' }}
    >
      <UsageCostPanel cost={cost} sessionCost={sessionCost} />
    </div>,
    document.body
  )
})

const UsageCostPanel = memo(function UsageCostPanel({
  cost,
  sessionCost,
}: {
  cost: UsageCost
  sessionCost: number | null
}) {
  const t = useTranslate()
  const lines = cost.lines.filter((line) => line.tokens > 0)
  const money = (amount: number) => t('usageCostMoney', { amount: formatAmount(amount) })
  return (
    <>
      <div className={styles.header}>
        <span className={styles.headerIcon}>
          <IconUsageOutline16 />
        </span>
        <span className={styles.title}>{t('usageCostTitle')}</span>
        <span className={styles.badge}>{t('usageCostEstimate')}</span>
        <span className={styles.amount}>{money(cost.amount)}</span>
      </div>
      <div className={styles.rate}>
        {t(cost.tier === 'peak' ? 'usageCostPeakRate' : 'usageCostOffPeakRate')}
      </div>
      {lines.length > 0 ? (
        <div className={styles.breakdown}>
          {lines.map((line) => {
            const output = line.kind === 'output'
            return (
              <div key={line.kind} className={styles.group}>
                <div className={styles.groupLabel}>
                  <div className={styles.groupPrimary}>
                    {t(output ? 'usageCostOutput' : 'usageCostInput')}
                  </div>
                  {output ? null : (
                    <div className={styles.groupSecondary}>
                      {t(line.kind === 'cacheHit' ? 'usageCostCacheHit' : 'usageCostCacheMiss')}
                    </div>
                  )}
                </div>
                <div className={styles.rows}>
                  <div className={styles.row}>
                    <span className={styles.rowLabel}>{t('usageCostUnitPrice')}</span>
                    <span className={styles.rowValue}>
                      {t('usageCostPrice', { price: String(line.unitPrice) })}
                    </span>
                  </div>
                  <div className={styles.row}>
                    <span className={styles.rowLabel}>{t('usageCostUsage')}</span>
                    <span className={styles.rowValue}>
                      {t('usageCostTokens', { count: line.tokens })}
                    </span>
                  </div>
                  <div className={styles.row}>
                    <span className={styles.rowLabel}>{t('usageCostAmount')}</span>
                    <span className={styles.rowValue}>{money(line.amount)}</span>
                  </div>
                </div>
              </div>
            )
          })}
        </div>
      ) : null}
      <div className={styles.footer}>
        <span className={styles.footerIcon}>
          <IconInfoOutline16 />
        </span>
        <div className={styles.footerText}>
          <div>{t('usageCostContext', { percent: cost.contextPercent })}</div>
          {sessionCost !== null ? (
            <div className={styles.sessionTotal}>
              {t('usageCostSessionTotal', { amount: money(sessionCost) })}
            </div>
          ) : null}
        </div>
      </div>
    </>
  )
})
