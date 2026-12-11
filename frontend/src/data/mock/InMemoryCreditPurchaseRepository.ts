import type { CreditProduct, CreditPurchase } from '../../domain/entities/creditPurchase'
import type { CreditPurchaseRepository } from '../../domain/repositories/CreditPurchaseRepository'
import type { MockDb } from './InMemoryRepositories'

const PRODUCTS: CreditProduct[] = [
  { code: 'credit-100', priceKrw: 1000, credits: 100 },
  { code: 'credit-550', priceKrw: 5000, credits: 550 },
  { code: 'credit-1200', priceKrw: 10000, credits: 1200 },
]

/** `--mode mockup` 대역: 모의 결제 주문을 쌓고 같은 mockDb 잔액에 더한다. */
export class InMemoryCreditPurchaseRepository implements CreditPurchaseRepository {
  private orders: CreditPurchase[] = []
  private readonly db: MockDb
  constructor(db: MockDb) {
    this.db = db
  }

  async products() { return PRODUCTS }
  async list() { return [...this.orders].sort((a, b) => b.createdAt.localeCompare(a.createdAt)) }
  async purchase(productCode: string, orderKey: string): Promise<CreditPurchase> {
    const existing = this.orders.find((o) => o.orderKey === orderKey)
    if (existing) return existing
    const product = PRODUCTS.find((p) => p.code === productCode)
    if (!product) throw new Error('알 수 없는 충전 상품입니다.')
    const row: CreditPurchase = {
      id: crypto.randomUUID(),
      productCode: product.code,
      priceKrw: product.priceKrw,
      credits: product.credits,
      status: 'paid',
      orderKey,
      createdAt: new Date().toISOString(),
    }
    this.orders.unshift(row)
    this.db.credits.credits += product.credits
    return row
  }
}
