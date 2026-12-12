import { z } from 'zod'

import type { ApiKeyItem, IssuedApiKey } from '../../domain/entities/apiKey'
import type { ApiKeyRepository } from '../../domain/repositories/ApiKeyRepository'
import { authVersion, protectedRequest } from './auth'
import { csrf } from './csrf'

const at = z.string().datetime({ offset: true })
const itemSchema = z.object({
  id: z.string().uuid(),
  name: z.string(),
  prefix: z.string(),
  createdAt: at,
  lastUsedAt: at.nullable(),
})
const issuedSchema = itemSchema.extend({ key: z.string().min(1) })
const path = '/api/v1/me/api-keys'

async function problemDetail(response: Response): Promise<string | null> {
  const body = await response.json().catch(() => null)
  const detail = z.object({ detail: z.string().min(1) }).safeParse(body)
  return detail.success ? detail.data.detail : null
}

/** 인증된 Core API Key API 구현. */
export class HttpApiKeyRepository implements ApiKeyRepository {
  private readonly fetcher?: typeof fetch
  constructor(fetcher?: typeof fetch) { this.fetcher = fetcher }

  private async send(method: string, url: string, body?: unknown, signal?: AbortSignal) {
    const version = authVersion()
    const limited = signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000)
    const headers: Record<string, string> = {}
    if (method !== 'GET') headers['X-CSRF-TOKEN'] = await csrf(limited)
    if (body !== undefined) headers['Content-Type'] = 'application/json'
    return protectedRequest(url, {
      method,
      signal: limited,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }, version, false, { fetcher: this.fetcher, allowHttpError: true })
  }

  async list(signal?: AbortSignal): Promise<ApiKeyItem[]> {
    const response = await this.send('GET', path, undefined, signal)
    if (!response.ok) throw new Error((await problemDetail(response)) ?? 'API Key 목록을 불러오지 못했어요.')
    return z.array(itemSchema).parse(await response.json())
  }

  async issue(name: string, signal?: AbortSignal): Promise<IssuedApiKey> {
    const response = await this.send('POST', path, { name }, signal)
    if (!response.ok) throw new Error((await problemDetail(response)) ?? 'API Key를 발급하지 못했어요.')
    return issuedSchema.parse(await response.json())
  }

  async revoke(id: string, signal?: AbortSignal): Promise<void> {
    const response = await this.send('DELETE', `${path}/${encodeURIComponent(id)}`, undefined, signal)
    if (response.status === 204) return
    throw new Error((await problemDetail(response)) ?? 'API Key를 폐기하지 못했어요.')
  }
}
