/** 요금제 표·내 구독. Core `/api/v1/plans`·`/me/plan`·`/me/plan-subscriptions`. */
export type PlanCode = 'free' | 'pro' | 'max'

export type PlanCatalogItem = {
  code: PlanCode
  name: string
  priceKrw: number
  credits: number
  mcpPerMinute: number
  mcpPerDay: number
}

export type MemberPlan = {
  plan: PlanCode
  startedAt: string | null
  expiresAt: string | null
  /** 오늘(KST) MCP API Key 호출 수. */
  mcpUsedToday: number
}

const RANK: Record<PlanCode, number> = { free: 0, pro: 1, max: 2 }

/** 현재보다 상위 요금제만 구독 가능(서버 PLAN_CHANGE_NOT_ALLOWED와 같음). */
export function isPlanUpgrade(current: PlanCode, target: PlanCode): boolean {
  return RANK[target] > RANK[current]
}

/** 구독 버튼이 잠긴 이유. 상위면 null. */
export function planSubscribeBlockReason(current: PlanCode, target: PlanCode): string | null {
  if (target === current) return '이미 이 요금제예요.'
  if (!isPlanUpgrade(current, target)) return '하위 요금제는 만료 뒤에만 바꿀 수 있어요.'
  return null
}
