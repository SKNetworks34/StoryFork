import { describe, expect, it, vi } from 'vitest'

import { isPlanUpgrade, planSubscribeBlockReason, type MemberPlan, type PlanCatalogItem } from '../entities/plan'
import type { PlanRepository } from '../repositories/PlanRepository'
import { PlanUseCase } from '../usecases/PlanUseCase'

const catalog: PlanCatalogItem[] = [
  { code: 'free', name: 'Free', priceKrw: 0, credits: 0, mcpPerMinute: 10, mcpPerDay: 300 },
  { code: 'pro', name: 'Pro', priceKrw: 9900, credits: 1100, mcpPerMinute: 30, mcpPerDay: 3000 },
  { code: 'max', name: 'Max', priceKrw: 29900, credits: 3600, mcpPerMinute: 60, mcpPerDay: 10000 },
]
const free: MemberPlan = { plan: 'free', startedAt: null, expiresAt: null, mcpUsedToday: 0 }
const pro: MemberPlan = { plan: 'pro', startedAt: '2026-12-01T00:00:00Z', expiresAt: '2026-12-31T00:00:00Z', mcpUsedToday: 12 }

const fake = (over: Partial<PlanRepository> = {}): PlanRepository => ({
  catalog: async () => catalog,
  current: async () => free,
  subscribe: async () => pro,
  ...over,
})

describe('PlanUseCase 상위 요금제 판정', () => {
  it('free→pro·pro→max만 상위이고 같은·하위는 막는다', () => {
    const uc = new PlanUseCase(fake())
    expect(uc.canSubscribe('free', 'pro')).toBe(true)
    expect(uc.canSubscribe('free', 'max')).toBe(true)
    expect(uc.canSubscribe('pro', 'max')).toBe(true)
    expect(uc.canSubscribe('pro', 'pro')).toBe(false)
    expect(uc.canSubscribe('pro', 'free')).toBe(false)
    expect(uc.canSubscribe('max', 'pro')).toBe(false)
    expect(isPlanUpgrade('free', 'pro')).toBe(true)
    expect(planSubscribeBlockReason('pro', 'pro')).toBe('이미 이 요금제예요.')
    expect(planSubscribeBlockReason('max', 'pro')).toBe('하위 요금제는 만료 뒤에만 바꿀 수 있어요.')
    expect(planSubscribeBlockReason('free', 'pro')).toBeNull()
  })

  it('목록·현재·구독을 저장소에 위임한다', async () => {
    const subscribe = vi.fn(async () => pro)
    const uc = new PlanUseCase(fake({ subscribe }))
    expect(await uc.catalog()).toEqual(catalog)
    expect(await uc.current()).toEqual(free)
    expect(await uc.subscribe('pro', 'ord-1')).toEqual(pro)
    expect(subscribe).toHaveBeenCalledWith('pro', 'ord-1', undefined)
  })
})
