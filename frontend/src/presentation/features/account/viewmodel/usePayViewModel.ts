import { useRef, useState } from 'react'

import { appContainer } from '../../../../app/appContainer'
import type { CreditProduct, CreditPurchase } from '../../../../domain/entities/creditPurchase'
import type { CreditPurchaseUseCase } from '../../../../domain/usecases/CreditPurchaseUseCase'
import { useAsyncData } from '../../../shared/useAsyncData'

const money = (n: number) => n.toLocaleString('ko-KR')

/** `/me/pay` 모의 충전·결제 내역. 크레딧 원장 overview는 Account VM이 맡는다. */
export function usePayViewModel(
  purchaseUseCase: CreditPurchaseUseCase = appContainer.resolve('creditPurchaseUseCase'),
) {
  const [error, setError] = useState('')
  const [busyCode, setBusyCode] = useState<string | null>(null)
  const busy = useRef(false)
  const products = useAsyncData((signal) => purchaseUseCase.products(signal), [purchaseUseCase])
  const purchases = useAsyncData((signal) => purchaseUseCase.list(signal), [purchaseUseCase])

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
  }
}

export type PayPurchaseState = {
  products: CreditProduct[]
  purchases: CreditPurchase[]
}
