import type { CreditProduct, CreditPurchase } from '../entities/creditPurchase'

/** 모의 결제 상품·구매·결제 내역 계약. */
export interface CreditPurchaseRepository {
  products(signal?: AbortSignal): Promise<CreditProduct[]>
  list(signal?: AbortSignal): Promise<CreditPurchase[]>
  purchase(productCode: string, orderKey: string, signal?: AbortSignal): Promise<CreditPurchase>
}
