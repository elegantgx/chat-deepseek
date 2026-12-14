import type { AccountGroup, AccountRow } from '../../../contract'
import type { HostError } from '../../app'

export const GROUP_RANK: Record<AccountGroup, number> = { User: 0, Admin: 1, Owner: 2 }

export type AccountAction = 'add' | 'password' | 'delete'

/** 操作者权限按最高组算，与后端 highestRank 一致 */
export function highestRank(groups: readonly AccountGroup[] | undefined): number {
  let rank = GROUP_RANK.User
  for (const group of groups ?? []) {
    if (GROUP_RANK[group] > rank) {
      rank = GROUP_RANK[group]
    }
  }
  return rank
}

export function roleLabel(groups: readonly AccountGroup[] | undefined): string {
  const rank = highestRank(groups)
  if (rank >= GROUP_RANK.Owner) {
    return '所有者'
  }
  if (rank >= GROUP_RANK.Admin) {
    return '管理员'
  }
  return '成员'
}

/** 与后端 canOperate 一致：Owner 可以操作任何人，其他角色只能操作权限严格更低的账户 */
export function canOperate(operatorRank: number, account: AccountRow): boolean {
  return operatorRank >= GROUP_RANK.Owner || highestRank(account.groups) < operatorRank
}

/** 头像块用用户名前两位，和效果图的 GX / CH / LI 一致 */
export function initials(username: string): string {
  return username.slice(0, 2).toUpperCase() || '—'
}

/** 写操作失败文案按 code 分支；message 只用于诊断，不能拿来驱动提示 */
export function failureText(action: AccountAction, error: HostError): string {
  switch (error.code) {
    case 'unauthenticated':
      return '登录已过期，请重新登录'
    case 'bad_request':
      return error.message
    case 'not_found':
      return '账户不存在'
    case 'conflict':
      return action === 'add' ? '用户名已存在' : error.message
    case 'permission_denied':
      // 同码有「只有 Owner 可以操作 X」「不能删除自己」「不能删除最后一名活动 Owner」
      // 等多种原因，直接展示后端 message，避免固定文案误报
      return error.message
    default:
      return error.message
  }
}

export function failureToast(action: AccountAction, error: HostError): string {
  return `${error.code}: ${failureText(action, error)}`
}
