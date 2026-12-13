// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { createAppStore } from '../../../../app/store'
import type { CreditProduct } from '../../../../domain/entities/creditPurchase'
import type { PlanCatalogItem } from '../../../../domain/entities/plan'
import { CreditPurchaseUseCase } from '../../../../domain/usecases/CreditPurchaseUseCase'
import { PlanUseCase } from '../../../../domain/usecases/PlanUseCase'
import { usePayViewModel } from './usePayViewModel'

const product: CreditProduct = { code: 'credits-1100', priceKrw: 9900, credits: 1100 }
const planItem: PlanCatalogItem = { code: 'pro', name: 'Pro', priceKrw: 9900, credits: 1100, mcpPerMinute: 30, mcpPerDay: 3000 }
const purchase = {
  id: '1', productCode: product.code, priceKrw: 9900, credits: 1100, status: 'paid' as const,
  orderKey: 'k', createdAt: '2026-12-01T00:00:00Z',
}
const member = { plan: 'free' as const, startedAt: null, expiresAt: null, mcpUsedToday: 0 }

function mount(
  purchaseRepo: { products?: ReturnType<typeof vi.fn>; list?: ReturnType<typeof vi.fn>; purchase?: ReturnType<typeof vi.fn> } = {},
  planRepo: { catalog?: ReturnType<typeof vi.fn>; current?: ReturnType<typeof vi.fn>; subscribe?: ReturnType<typeof vi.fn> } = {},
) {
  const purchases = {
    products: vi.fn(async () => [product]),
    list: vi.fn(async () => []),
    purchase: vi.fn(async () => purchase),
    ...purchaseRepo,
  }
  const plans = {
    catalog: vi.fn(async () => [planItem]),
    current: vi.fn(async () => member),
    subscribe: vi.fn(async () => ({ ...member, plan: 'pro' as const })),
    ...planRepo,
  }
  const purchaseUseCase = new CreditPurchaseUseCase(purchases as never)
  const planUseCase = new PlanUseCase(plans as never)
  const store = createAppStore({ role: 'user' })
  const wrapper = ({ children }: { children: ReactNode }) => <Provider store={store}>{children}</Provider>
  return {
    purchases,
    plans,
    ...renderHook(() => usePayViewModel(purchaseUseCase, planUseCase), { wrapper }),
  }
}

beforeEach(() => {
  vi.spyOn(window, 'confirm').mockReturnValue(true)
  vi.spyOn(crypto, 'randomUUID').mockReturnValue('00000000-0000-4000-8000-000000000001')
})
afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('usePayViewModel', () => {
  it('확인을 취소하면 구매·구독을 보내지 않는다', async () => {
    vi.mocked(window.confirm).mockReturnValue(false)
    const { result, purchases, plans } = mount()
    await waitFor(() => expect(result.current.products).toHaveLength(1))
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(false) })
    await act(async () => { expect(await result.current.subscribe(planItem, vi.fn())).toBe(false) })
    expect(purchases.purchase).not.toHaveBeenCalled()
    expect(plans.subscribe).not.toHaveBeenCalled()
  })

  it('busy 중이면 두 번째 충전·구독을 막는다', async () => {
    let release!: () => void
    const gate = new Promise<typeof purchase>((resolve) => { release = () => resolve(purchase) })
    const { result, purchases } = mount({ purchase: vi.fn(() => gate) })
    await waitFor(() => expect(result.current.products).toHaveLength(1))
    let first!: Promise<unknown>
    await act(async () => { first = result.current.buy(product, vi.fn()) })
    await waitFor(() => expect(result.current.busyCode).toBe(product.code))
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(false) })
    expect(purchases.purchase).toHaveBeenCalledTimes(1)
    release()
    await act(async () => { await first })
  })

  it('성공하면 내역·요금제를 다시 읽고, 실패는 한국어 문구를 남긴다', async () => {
    const onGranted = vi.fn()
    const { result, purchases, plans } = mount()
    await waitFor(() => expect(result.current.memberPlan?.plan).toBe('free'))
    const listCalls = purchases.list.mock.calls.length
    await act(async () => { expect(await result.current.buy(product, onGranted)).toBe(true) })
    expect(onGranted).toHaveBeenCalled()
    expect(purchases.list.mock.calls.length).toBeGreaterThan(listCalls)

    const { result: failVm } = mount({ purchase: vi.fn(async () => { throw new Error('이미 처리된 주문이에요.') }) })
    await waitFor(() => expect(failVm.current.products).toHaveLength(1))
    await act(async () => { expect(await failVm.current.buy(product, vi.fn())).toBe(false) })
    expect(failVm.current.error).toBe('이미 처리된 주문이에요.')

    const { result: bare } = mount({ purchase: vi.fn(async () => { throw 'x' }) })
    await waitFor(() => expect(bare.current.products).toHaveLength(1))
    await act(async () => { expect(await bare.current.buy(product, vi.fn())).toBe(false) })
    expect(bare.current.error).toBe('크레딧을 충전하지 못했어요.')

    const currentCalls = plans.current.mock.calls.length
    await act(async () => { expect(await result.current.subscribe(planItem, vi.fn())).toBe(true) })
    expect(plans.current.mock.calls.length).toBeGreaterThan(currentCalls)

    const { result: planFail } = mount({}, { subscribe: vi.fn(async () => { throw 'x' }) })
    await waitFor(() => expect(planFail.current.planCatalog).toHaveLength(1))
    await act(async () => { expect(await planFail.current.subscribe(planItem, vi.fn())).toBe(false) })
    expect(planFail.current.planError).toBe('요금제를 구독하지 못했어요.')
  })

  it('시간 초과 뒤 재시도는 같은 orderKey를 쓴다', async () => {
    const uuid = vi.mocked(crypto.randomUUID)
    uuid
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000aa')
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000bb')
    const { result, purchases } = mount({
      purchase: vi.fn()
        .mockRejectedValueOnce(new DOMException('The operation was aborted.', 'TimeoutError'))
        .mockResolvedValueOnce(purchase),
    })
    await waitFor(() => expect(result.current.products).toHaveLength(1))
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(false) })
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(true) })
    expect(purchases.purchase.mock.calls.map((c) => c[1])).toEqual([
      '00000000-0000-4000-8000-0000000000aa',
      '00000000-0000-4000-8000-0000000000aa',
    ])
  })

  it('4xx 뒤 재시도는 새 orderKey를 쓴다', async () => {
    const uuid = vi.mocked(crypto.randomUUID)
    uuid
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000cc')
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000dd')
    const { result, purchases } = mount({
      purchase: vi.fn()
        .mockRejectedValueOnce(new Error('이미 처리된 주문이에요.', { cause: 409 }))
        .mockResolvedValueOnce(purchase),
    })
    await waitFor(() => expect(result.current.products).toHaveLength(1))
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(false) })
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(true) })
    expect(purchases.purchase.mock.calls.map((c) => c[1])).toEqual([
      '00000000-0000-4000-8000-0000000000cc',
      '00000000-0000-4000-8000-0000000000dd',
    ])
  })

  it('성공 뒤 다음 구매는 새 orderKey를 쓴다', async () => {
    const uuid = vi.mocked(crypto.randomUUID)
    uuid
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000ee')
      .mockReturnValueOnce('00000000-0000-4000-8000-0000000000ff')
    const { result, purchases } = mount()
    await waitFor(() => expect(result.current.products).toHaveLength(1))
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(true) })
    await act(async () => { expect(await result.current.buy(product, vi.fn())).toBe(true) })
    expect(purchases.purchase.mock.calls.map((c) => c[1])).toEqual([
      '00000000-0000-4000-8000-0000000000ee',
      '00000000-0000-4000-8000-0000000000ff',
    ])
  })
})
