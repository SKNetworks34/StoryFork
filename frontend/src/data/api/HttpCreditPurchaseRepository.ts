import { z } from 'zod'

import type { CreditProduct, CreditPurchase } from '../../domain/entities/creditPurchase'
import type { CreditPurchaseRepository } from '../../domain/repositories/CreditPurchaseRepository'
import { authVersion, protectedRequest } from './auth'
import { csrf } from './csrf'

const at = z.string().datetime({ offset: true })
const productSchema = z.object({ code: z.string(), priceKrw: z.number(), credits: z.number() })
const purchaseSchema = z.object({
  id: z.string(),
  productCode: z.string(),
  priceKrw: z.number(),
  credits: z.number(),
  status: z.literal('paid'),
  orderKey: z.string(),
  createdAt: at,
})

const FAIL = '크레딧을 충전하지 못했어요.'

/** 인증된 Core 모의 결제 API. 실패 시 서버 detail을 그대로 던진다. */
export class HttpCreditPurchaseRepository implements CreditPurchaseRepository {
  private readonly fetcher?: typeof fetch
  constructor(fetcher?: typeof fetch) { this.fetcher = fetcher }

  private async call(path: string, init: RequestInit = {}, signal?: AbortSignal): Promise<Response> {
    const version = authVersion()
    const limited = signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000)
    return protectedRequest(path, { ...init, signal: limited }, version, false, { fetcher: this.fetcher, allowHttpError: true })
  }

  private async fail(response: Response): Promise<never> {
    const body = z.object({ detail: z.string().min(1) }).safeParse(await response.json().catch(() => null))
    throw new Error(body.success ? body.data.detail : FAIL, { cause: response.status })
  }

  async products(signal?: AbortSignal): Promise<CreditProduct[]> {
    const response = await this.call('/api/v1/credit-products', {}, signal)
    if (!response.ok) await this.fail(response)
    return z.array(productSchema).parse(await response.json())
  }

  async list(signal?: AbortSignal): Promise<CreditPurchase[]> {
    const response = await this.call('/api/v1/me/credit-purchases', {}, signal)
    if (!response.ok) await this.fail(response)
    return z.array(purchaseSchema).parse(await response.json())
  }

  async purchase(productCode: string, orderKey: string, signal?: AbortSignal): Promise<CreditPurchase> {
    const limited = signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000)
    const response = await this.call('/api/v1/me/credit-purchases', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': await csrf(limited) },
      body: JSON.stringify({ productCode, orderKey }),
    }, signal)
    if (!response.ok) await this.fail(response)
    return purchaseSchema.parse(await response.json())
  }
}
