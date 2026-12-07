/** 页面通用的展示格式化：RFC 3339 时间与字节数，不引日期 / 单位库。 */

const pad = (value: number): string => String(value).padStart(2, '0')

/**
 * RFC 3339 → `2026-11-27 01:44`（本地时区）。
 * 解析失败返回 null，由调用方决定回退成原值还是「—」。
 */
export function formatDateTime(value: string): string | null {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return null
  }
  const day = `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
  return `${day} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 字节数 → `48.2 MB`；小于 1 KB 时不带小数 */
export function formatBytes(bytes: number): string {
  const units = ['B', 'KB', 'MB', 'GB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024
    unit += 1
  }
  return `${value.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}
