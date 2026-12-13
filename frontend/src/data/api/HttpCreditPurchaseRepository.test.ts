import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import '../../test/testLocks'
import { login } from './auth'
import { HttpCreditPurchaseRepository } from './HttpCreditPurchaseRepository'

type Call = [string, { method?: string; headers: Record<string, string>; body?: string }]
const callsOf = (f: { mock: { calls: unknown[] } }) => f.mock.calls as Call[]

const product = { code: 'credits-1100', priceKrw: 9900, credits: 1100 }
const purchase = {
  id: '11111111-1111-1111-1111-111111111111',
  productCode: 'credits-1100',
  priceKrw: 9900,
  credits: 1100,
  status: 'paid' as const,
  orderKey: 'order-1',
  createdAt: '2026-12-01T00:00:00Z',
}

beforeEach(async () => {
  vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/csrf')
    ? Response.json({ csrfToken: 'n-csrf' })
    : Response.json({ accessToken: 'n-bearer', user: { id: 'u1', email: 'u1@example.invalid', nickname: 'U', operator: false } })))
  await login('u1@example.invalid', 'test-password')
})
afterEach(() => vi.unstubAllGlobals())

describe('HttpCreditPurchaseRepository', () => {
  it('충전 POST에 CSRF 헤더를 넣고 응답을 파싱한다', async () => {
    const fetcher = vi.fn(async () => Response.json(purchase, { status: 201 }))
    expect(await new HttpCreditPurchaseRepository(fetcher).purchase('credits-1100', 'order-1')).toEqual(purchase)
    const [url, init] = callsOf(fetcher)[0]
    expect(url).toBe('/api/v1/me/credit-purchases')
    expect(init.method).toBe('POST')
    expect(init.headers['X-CSRF-TOKEN']).toBe('n-csrf')
    expect(init.headers.Authorization).toBe('Bearer n-bearer')
    expect(JSON.parse(init.body!)).toEqual({ productCode: 'credits-1100', orderKey: 'order-1' })
  })

  it('서버 detail이 없으면 한국어 고정 문구로 실패하고 status를 cause에 싣는다', async () => {
    const err = await new HttpCreditPurchaseRepository(vi.fn(async () => new Response(null, { status: 403 }))).purchase('a', 'b').then(
      () => null,
      (e: unknown) => e,
    )
    expect(err).toMatchObject({ message: '크레딧을 충전하지 못했어요.', cause: 403 })
  })

  it('서버 detail이 있으면 그대로 던지고 status를 cause에 싣는다', async () => {
    const err = await new HttpCreditPurchaseRepository(vi.fn(async () => Response.json({ detail: '이미 처리된 주문이에요.' }, { status: 409 }))).purchase('a', 'b').then(
      () => null,
      (e: unknown) => e,
    )
    expect(err).toMatchObject({ message: '이미 처리된 주문이에요.', cause: 409 })
  })

  it('상품·내역 목록을 읽는다', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(Response.json([product]))
      .mockResolvedValueOnce(Response.json([purchase]))
    const repo = new HttpCreditPurchaseRepository(fetcher)
    expect(await repo.products()).toEqual([product])
    expect(await repo.list()).toEqual([purchase])
  })
})
