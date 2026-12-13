import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import '../../test/testLocks'
import { login } from './auth'
import { HttpPlanRepository } from './HttpPlanRepository'

type Call = [string, { method?: string; headers: Record<string, string>; body?: string }]
const callsOf = (f: { mock: { calls: unknown[] } }) => f.mock.calls as Call[]

const catalog = { code: 'pro' as const, name: 'Pro', priceKrw: 9900, credits: 1100, mcpPerMinute: 30, mcpPerDay: 3000 }
const member = { plan: 'pro' as const, startedAt: '2026-12-01T00:00:00Z', expiresAt: '2027-01-01T00:00:00Z', mcpUsedToday: 0 }

beforeEach(async () => {
  vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/csrf')
    ? Response.json({ csrfToken: 'n-csrf' })
    : Response.json({ accessToken: 'n-bearer', user: { id: 'u1', email: 'u1@example.invalid', nickname: 'U', operator: false } })))
  await login('u1@example.invalid', 'test-password')
})
afterEach(() => vi.unstubAllGlobals())

describe('HttpPlanRepository', () => {
  it('구독 POST에 CSRF 헤더를 넣고 응답을 파싱한다', async () => {
    const fetcher = vi.fn(async () => Response.json(member, { status: 201 }))
    expect(await new HttpPlanRepository(fetcher).subscribe('pro', 'order-1')).toEqual(member)
    const [url, init] = callsOf(fetcher)[0]
    expect(url).toBe('/api/v1/me/plan-subscriptions')
    expect(init.method).toBe('POST')
    expect(init.headers['X-CSRF-TOKEN']).toBe('n-csrf')
    expect(JSON.parse(init.body!)).toEqual({ plan: 'pro', orderKey: 'order-1' })
  })

  it('서버 detail이 없으면 한국어 고정 문구로 실패하고 status를 cause에 싣는다', async () => {
    const err = await new HttpPlanRepository(vi.fn(async () => new Response(null, { status: 403 }))).subscribe('pro', 'k').then(
      () => null,
      (e: unknown) => e,
    )
    expect(err).toMatchObject({ message: '요금제를 구독하지 못했어요.', cause: 403 })
  })

  it('요금제 표·현재 구독을 읽는다', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(Response.json([catalog]))
      .mockResolvedValueOnce(Response.json(member))
    const repo = new HttpPlanRepository(fetcher)
    expect(await repo.catalog()).toEqual([catalog])
    expect(await repo.current()).toEqual(member)
  })
})
