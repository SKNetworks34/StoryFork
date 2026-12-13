import { useRef, useState } from 'react'

import { appContainer } from '../../../../app/appContainer'
import type { CreditProduct } from '../../../../domain/entities/creditPurchase'
import type { PlanCatalogItem, PlanCode } from '../../../../domain/entities/plan'
import type { CreditPurchaseUseCase } from '../../../../domain/usecases/CreditPurchaseUseCase'
import type { PlanUseCase } from '../../../../domain/usecases/PlanUseCase'
import { useAsyncData } from '../../../shared/useAsyncData'

const money = (n: number) => n.toLocaleString('ko-KR')
const BUY_FAIL = '크레딧을 충전하지 못했어요.'
const PLAN_FAIL = '요금제를 구독하지 못했어요.'

/** `/me/pay` 모의 충전·요금제·결제 내역. 크레딧 원장 overview는 Account VM이 맡는다. */
export function usePayViewModel(
  purchaseUseCase: CreditPurchaseUseCase = appContainer.resolve('creditPurchaseUseCase'),
  planUseCase: PlanUseCase = appContainer.resolve('planUseCase'),
) {
  const [error, setError] = useState('')
  const [busyCode, setBusyCode] = useState<string | null>(null)
  const [planError, setPlanError] = useState('')
  const [busyPlan, setBusyPlan] = useState<PlanCode | null>(null)
  const busy = useRef(false)
  // ponytail: 화면 떠나면 폐기(새로고침·탭 간 보존 없음). 필요하면 sessionStorage.
  const pendingBuyKeys = useRef<Record<string, string>>({})
  const pendingPlanKeys = useRef<Partial<Record<PlanCode, string>>>({})
  const products = useAsyncData((signal) => purchaseUseCase.products(signal), [purchaseUseCase])
  const purchases = useAsyncData((signal) => purchaseUseCase.list(signal), [purchaseUseCase])
  const planCatalog = useAsyncData((signal) => planUseCase.catalog(signal), [planUseCase])
  const memberPlan = useAsyncData((signal) => planUseCase.current(signal), [planUseCase])
  const currentPlan = (memberPlan.data?.plan ?? 'free') as PlanCode
  const planReady = !memberPlan.isLoading && !memberPlan.isError && memberPlan.data != null
  const clearOnClientReject = (e: unknown) => {
    const status = e instanceof Error && typeof e.cause === 'number' ? e.cause : undefined
    return status != null && status >= 400 && status < 500
  }

  return {
    products: products.data ?? [],
    productsLoading: products.isLoading,
    productsError: products.isError,
    retryProducts: products.retry,
    purchases: purchases.data ?? [],
    purchasesLoading: purchases.isLoading,
    purchasesError: purchases.isError,
    retryPurchases: purchases.retry,
    error,
    busyCode,
    planCatalog: planCatalog.data ?? [],
    planCatalogLoading: planCatalog.isLoading,
    planCatalogError: planCatalog.isError,
    retryPlanCatalog: planCatalog.retry,
    memberPlan: memberPlan.data,
    memberPlanLoading: memberPlan.isLoading,
    memberPlanError: memberPlan.isError,
    retryMemberPlan: memberPlan.retry,
    planError,
    busyPlan,
    canSubscribe: (target: PlanCode) => planReady && planUseCase.canSubscribe(currentPlan, target),
    subscribeBlockReason: (target: PlanCode) => {
      if (memberPlan.isLoading || !planReady) return '요금제를 확인한 뒤 구독할 수 있어요.'
      return planUseCase.subscribeBlockReason(currentPlan, target)
    },
    /** 확인 뒤 구매. 응답 없는/5xx 주문은 같은 orderKey로 재시도. 성공하면 true. */
    buy: async (product: CreditProduct, onGranted: () => void): Promise<boolean> => {
      if (busy.current) return false
      const ok = window.confirm(
        `모의 결제입니다. 실제로 결제되지 않아요.\n\n${money(product.priceKrw)}원 · ${money(product.credits)} 크레딧\n충전할까요?`,
      )
      if (!ok) return false
      const orderKey = pendingBuyKeys.current[product.code] ?? crypto.randomUUID()
      pendingBuyKeys.current[product.code] = orderKey
      busy.current = true
      setBusyCode(product.code)
      setError('')
      try {
        await purchaseUseCase.purchase(product.code, orderKey)
        delete pendingBuyKeys.current[product.code]
        purchases.retry()
        onGranted()
        return true
      } catch (e) {
        if (clearOnClientReject(e)) delete pendingBuyKeys.current[product.code]
        setError(e instanceof Error ? e.message : BUY_FAIL)
        return false
      } finally {
        busy.current = false
        setBusyCode(null)
      }
    },
    /** 상위 요금제 모의 구독. 응답 없는/5xx는 같은 orderKey 재시도. */
    subscribe: async (item: PlanCatalogItem, onGranted: () => void): Promise<boolean> => {
      if (busy.current) return false
      if (!planReady || !planUseCase.canSubscribe(currentPlan, item.code)) return false
      const ok = window.confirm(
        `모의 결제입니다. 실제로 결제되지 않아요.\n\n${item.name} · ${money(item.priceKrw)}원 · ${money(item.credits)} 크레딧\n구독할까요?`,
      )
      if (!ok) return false
      const orderKey = pendingPlanKeys.current[item.code] ?? crypto.randomUUID()
      pendingPlanKeys.current[item.code] = orderKey
      busy.current = true
      setBusyPlan(item.code)
      setPlanError('')
      try {
        await planUseCase.subscribe(item.code, orderKey)
        delete pendingPlanKeys.current[item.code]
        memberPlan.retry()
        purchases.retry()
        onGranted()
        return true
      } catch (e) {
        if (clearOnClientReject(e)) delete pendingPlanKeys.current[item.code]
        setPlanError(e instanceof Error ? e.message : PLAN_FAIL)
        return false
      } finally {
        busy.current = false
        setBusyPlan(null)
      }
    },
  }
}
