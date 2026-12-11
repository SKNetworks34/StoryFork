import type { MemberPlan, PlanCatalogItem, PlanCode } from '../../domain/entities/plan'
import { isPlanUpgrade } from '../../domain/entities/plan'
import type { PlanRepository } from '../../domain/repositories/PlanRepository'

const CATALOG: PlanCatalogItem[] = [
  { code: 'free', name: 'Free', priceKrw: 0, credits: 0, mcpPerMinute: 10, mcpPerDay: 300 },
  { code: 'pro', name: 'Pro', priceKrw: 9900, credits: 1100, mcpPerMinute: 30, mcpPerDay: 3000 },
  { code: 'max', name: 'Max', priceKrw: 29900, credits: 3600, mcpPerMinute: 60, mcpPerDay: 10000 },
]

/** `--mode mockup` 대역: 요금제 구독을 메모리에만 둔다. */
export class InMemoryPlanRepository implements PlanRepository {
  private mine: MemberPlan = { plan: 'free', startedAt: null, expiresAt: null, mcpUsedToday: 0 }
  private orders = new Map<string, MemberPlan>()

  async catalog() { return CATALOG }
  async current() { return { ...this.mine } }
  async subscribe(plan: PlanCode, orderKey: string): Promise<MemberPlan> {
    const hit = this.orders.get(orderKey)
    if (hit) return { ...hit }
    if (!isPlanUpgrade(this.mine.plan, plan)) {
      throw new Error('같은 요금제나 하위 요금제는 만료 뒤에만 바꿀 수 있어요.')
    }
    const item = CATALOG.find((p) => p.code === plan)
    if (!item || item.priceKrw <= 0) throw new Error('알 수 없는 요금제입니다.')
    const startedAt = new Date().toISOString()
    const expiresAt = new Date(Date.now() + 30 * 24 * 3600 * 1000).toISOString()
    this.mine = { plan, startedAt, expiresAt, mcpUsedToday: this.mine.mcpUsedToday }
    this.orders.set(orderKey, { ...this.mine })
    return { ...this.mine }
  }
}
