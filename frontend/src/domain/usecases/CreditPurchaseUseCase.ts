import type { CreditPurchaseRepository } from '../repositories/CreditPurchaseRepository'

/** 계정 > 결제 내역의 모의 충전·결제 내역. */
export class CreditPurchaseUseCase {
  private readonly repository: CreditPurchaseRepository
  constructor(repository: CreditPurchaseRepository) { this.repository = repository }

  products(signal?: AbortSignal) { return this.repository.products(signal) }
  list(signal?: AbortSignal) { return this.repository.list(signal) }
  purchase(productCode: string, orderKey: string, signal?: AbortSignal) {
    return this.repository.purchase(productCode, orderKey, signal)
  }
}
