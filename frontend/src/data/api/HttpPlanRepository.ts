import { z } from 'zod'

import type { MemberPlan, PlanCatalogItem, PlanCode } from '../../domain/entities/plan'
import type { PlanRepository } from '../../domain/repositories/PlanRepository'
import { authVersion, protectedRequest } from './auth'
import { csrf } from './csrf'

const planCode = z.enum(['free', 'pro', 'max'])
const at = z.string().datetime({ offset: true })
const catalogSchema = z.object({
  code: planCode,
  name: z.string(),
  priceKrw: z.number(),
  credits: z.number(),
  mcpPerMinute: z.number(),
  mcpPerDay: z.number(),
})
const memberSchema = z.object({
  plan: planCode,
  startedAt: at.nullable(),
  expiresAt: at.nullable(),
  mcpUsedToday: z.number().int().nonnegative(),
})

const FAIL = '요금제를 구독하지 못했어요.'

/** 인증된 Core 요금제 API. 실패 시 서버 detail을 그대로 던진다. */
export class HttpPlanRepository implements PlanRepository {
  private readonly fetcher?: typeof fetch
  constructor(fetcher?: typeof fetch) { this.fetcher = fetcher }

  private async call(path: string, init: RequestInit = {}, signal?: AbortSignal): Promise<Response> {
    const version = authVersion()
    const limited = signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000)
    return protectedRequest(path, { ...init, signal: limited }, version, false, { fetcher: this.fetcher, allowHttpError: true })
  }

  private async fail(response: Response): Promise<never> {
    const body = z.object({ detail: z.string().min(1) }).safeParse(await response.json().catch(() => null))
    throw new Error(body.success ? body.data.detail : FAIL, { cause: response.status })
  }

  async catalog(signal?: AbortSignal): Promise<PlanCatalogItem[]> {
    const response = await this.call('/api/v1/plans', {}, signal)
    if (!response.ok) await this.fail(response)
    return z.array(catalogSchema).parse(await response.json())
  }

  async current(signal?: AbortSignal): Promise<MemberPlan> {
    const response = await this.call('/api/v1/me/plan', {}, signal)
    if (!response.ok) await this.fail(response)
    return memberSchema.parse(await response.json())
  }

  async subscribe(plan: PlanCode, orderKey: string, signal?: AbortSignal): Promise<MemberPlan> {
    const limited = signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000)
    const response = await this.call('/api/v1/me/plan-subscriptions', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': await csrf(limited) },
      body: JSON.stringify({ plan, orderKey }),
    }, signal)
    if (!response.ok) await this.fail(response)
    return memberSchema.parse(await response.json())
  }
}
