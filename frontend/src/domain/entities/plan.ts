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

/** 서버 PlanCatalog과 같은 상수. 화면·문서·목업이 함께 쓴다. */
export const PLAN_CATALOG: PlanCatalogItem[] = [
  { code: 'free', name: 'Free', priceKrw: 0, credits: 0, mcpPerMinute: 10, mcpPerDay: 300 },
  { code: 'pro', name: 'Pro', priceKrw: 9900, credits: 1100, mcpPerMinute: 30, mcpPerDay: 3000 },
  { code: 'max', name: 'Max', priceKrw: 29900, credits: 3600, mcpPerMinute: 60, mcpPerDay: 10000 },
]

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
