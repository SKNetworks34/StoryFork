/** 모의 결제 충전 상품·주문. Core `/api/v1/credit-products`·`/me/credit-purchases`. */
export type CreditProduct = { code: string; priceKrw: number; credits: number }
export type CreditPurchase = {
  id: string
  productCode: string
  priceKrw: number
  credits: number
  status: 'paid'
  orderKey: string
  createdAt: string
}
