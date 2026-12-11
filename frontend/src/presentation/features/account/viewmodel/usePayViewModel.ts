import { useRef, useState } from 'react'

import { appContainer } from '../../../../app/appContainer'
import type { CreditProduct } from '../../../../domain/entities/creditPurchase'
import type { PlanCatalogItem, PlanCode } from '../../../../domain/entities/plan'
import type { CreditPurchaseUseCase } from '../../../../domain/usecases/CreditPurchaseUseCase'
import type { PlanUseCase } from '../../../../domain/usecases/PlanUseCase'
import { useAsyncData } from '../../../shared/useAsyncData'

const money = (n: number) => n.toLocaleString('ko-KR')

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
  const products = useAsyncData((signal) => purchaseUseCase.products(signal), [purchaseUseCase])
  const purchases = useAsyncData((signal) => purchaseUseCase.list(signal), [purchaseUseCase])
  const planCatalog = useAsyncData((signal) => planUseCase.catalog(signal), [planUseCase])
  const memberPlan = useAsyncData((signal) => planUseCase.current(signal), [planUseCase])
  const currentPlan = (memberPlan.data?.plan ?? 'free') as PlanCode
  const planReady = !memberPlan.isLoading && !memberPlan.isError && memberPlan.data != null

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
    currentPlan,
    planError,
    busyPlan,
    canSubscribe: (target: PlanCode) => planReady && planUseCase.canSubscribe(currentPlan, target),
    subscribeBlockReason: (target: PlanCode) => {
      if (memberPlan.isLoading || !planReady) return '요금제를 확인한 뒤 구독할 수 있어요.'
      return planUseCase.subscribeBlockReason(currentPlan, target)
    },
    /** 확인 대화에서 orderKey를 한 번 만들고, 승인 시에만 구매한다. 성공하면 true. */
    buy: async (product: CreditProduct, onGranted: () => void): Promise<boolean> => {
      if (busy.current) return false
      const orderKey = crypto.randomUUID()
      const ok = window.confirm(
        `모의 결제입니다. 실제로 결제되지 않아요.\n\n${money(product.priceKrw)}원 · ${money(product.credits)} 크레딧\n충전할까요?`,
      )
      if (!ok) return false
      busy.current = true
      setBusyCode(product.code)
      setError('')
      try {
        await purchaseUseCase.purchase(product.code, orderKey)
        purchases.retry()
        onGranted()
        return true
      } catch (e) {
        setError(e instanceof Error ? e.message : 'Request failed')
        return false
      } finally {
        busy.current = false
        setBusyCode(null)
      }
    },
    /** 상위 요금제 모의 구독. 성공하면 요금제·잔액을 다시 읽는다. */
    subscribe: async (item: PlanCatalogItem, onGranted: () => void): Promise<boolean> => {
      if (busy.current) return false
      if (!planReady || !planUseCase.canSubscribe(currentPlan, item.code)) return false
      const orderKey = crypto.randomUUID()
      const ok = window.confirm(
        `모의 결제입니다. 실제로 결제되지 않아요.\n\n${item.name} · ${money(item.priceKrw)}원 · ${money(item.credits)} 크레딧\n구독할까요?`,
      )
      if (!ok) return false
      busy.current = true
      setBusyPlan(item.code)
      setPlanError('')
      try {
        await planUseCase.subscribe(item.code, orderKey)
        memberPlan.retry()
        purchases.retry()
        onGranted()
        return true
      } catch (e) {
        setPlanError(e instanceof Error ? e.message : 'Request failed')
        return false
      } finally {
        busy.current = false
        setBusyPlan(null)
      }
    },
  }
}
