import { useCallback, useEffect, useState } from 'react'
import { useHostEvent, useRequest } from '../../app'
import type { ServiceLogEvent } from '../../../contract'
import type { LogLine } from '../../ui'
import { clockTime, parseLogLine } from './logs'

/** 日志快照默认取最近 200 行；界面不做轮询，增量靠事件 */
const LOG_TAIL = 200

/** 「查看全部日志」一次取到后端上限；再多的部分由后端按 5000 截断 */
const LOG_TAIL_FULL = 5000

/** 事件只追加；快照最多 5000 行，内存里也保持同样的上限 */
const LINES_LIMIT = 5000

function isServiceLogEvent(value: unknown): value is ServiceLogEvent {
  if (typeof value !== 'object' || value === null) {
    return false
  }
  const { line, stream } = value as { line?: unknown; stream?: unknown }
  return typeof line === 'string' && (stream === 'stdout' || stream === 'stderr')
}

/**
 * 服务日志的读写状态：快照负责替换、事件只追加。
 * 两者都不做轮询，查看全部日志只是把同一条读取路径的 tail 提到后端上限。
 */
export function useServiceLogs() {
  // 「查看全部日志」把 tail 提到后端上限，复用同一条读取路径，不新增方法。
  const [fullLogs, setFullLogs] = useState(false)
  const logs = useRequest('service.logs', {
    tail: fullLogs ? LOG_TAIL_FULL : LOG_TAIL,
  })
  const [lines, setLines] = useState<LogLine[]>([])

  // 快照是权威、事件只追加；快照回来时整段替换是刻意行为，不做快照/事件的复杂合并。
  useEffect(() => {
    if (!logs.data) {
      return
    }
    const now = clockTime()
    setLines(logs.data.lines.map((line) => parseLogLine(line, now)))
  }, [logs.data])

  useHostEvent('event.service.log', (params) => {
    if (!isServiceLogEvent(params)) {
      return
    }
    const now = clockTime()
    const incoming = params.line
      .split(/\r?\n/)
      .filter((line) => line.trim() !== '')
      .map((line) => parseLogLine(line, now))
    if (incoming.length === 0) {
      return
    }
    setLines((current) => {
      const next = [...current, ...incoming]
      // 事件可以比快照多得多；只保留最近 5000 行，避免长时间运行后内存无限增长
      return next.length > LINES_LIMIT ? next.slice(-LINES_LIMIT) : next
    })
  })

  const clear = useCallback(() => {
    // 只清本地显示；下一次读取或事件会重新填充
    setLines([])
  }, [])

  const showFullLogs = useCallback(() => {
    setFullLogs(true)
  }, [])

  return {
    lines,
    loading: logs.loading,
    error: logs.error,
    loaded: logs.data !== null,
    truncated: logs.data?.truncated ?? false,
    fullLogs,
    // 快照一行都没有说明没有日志来源（从未启动过，平台也没有 journal）：
    // 点「查看全部」只会再取一次空数组，收口链接没有意义。
    noLogSource: logs.data !== null && logs.data.lines.length === 0,
    showFullLogs,
    clear,
    reload: logs.reload,
  }
}
