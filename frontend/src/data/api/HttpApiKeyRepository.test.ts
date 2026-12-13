import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import '../../test/testLocks'
import { login } from './auth'
import { HttpApiKeyRepository } from './HttpApiKeyRepository'

type Call = [string, { method?: string; headers: Record<string, string>; body?: string }]
const callsOf = (f: { mock: { calls: unknown[] } }) => f.mock.calls as Call[]

const item = {
  id: '11111111-1111-4111-8111-111111111111',
  name: 'Cursor',
  prefix: 'sfk_abcd',
  createdAt: '2026-12-01T00:00:00Z',
  lastUsedAt: null,
}
/** Core ApiKeyIssuedResponse — lastUsedAt 없음. */
const issuedBody = {
  id: item.id,
  name: item.name,
  prefix: item.prefix,
  createdAt: item.createdAt,
  key: 'sfk_abcdXXXXYYYY',
}

beforeEach(async () => {
  vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/csrf')
    ? Response.json({ csrfToken: 'n-csrf' })
    : Response.json({ accessToken: 'n-bearer', user: { id: 'u1', email: 'u1@example.invalid', nickname: 'U', operator: false } })))
  await login('u1@example.invalid', 'test-password')
})
afterEach(() => vi.unstubAllGlobals())

describe('HttpApiKeyRepository', () => {
  it('발급 POST에 CSRF를 보내고 lastUsedAt 없는 서버 응답을 파싱한다', async () => {
    const fetcher = vi.fn(async () => Response.json(issuedBody, { status: 201 }))
    expect(await new HttpApiKeyRepository(fetcher).issue('Cursor')).toEqual({ ...issuedBody, lastUsedAt: null })
    const [url, init] = callsOf(fetcher)[0]
    expect(url).toBe('/api/v1/me/api-keys')
    expect(init.method).toBe('POST')
    expect(init.headers['X-CSRF-TOKEN']).toBe('n-csrf')
    expect(JSON.parse(init.body!)).toEqual({ name: 'Cursor' })
  })

  it('발급 응답 형식이 다르면 zod 원문 대신 한국어로 실패한다', async () => {
    await expect(new HttpApiKeyRepository(vi.fn(async () => Response.json({ id: 'x' }, { status: 201 }))).issue('a'))
      .rejects.toThrow('API Key를 발급하지 못했어요.')
  })

  it('목록·폐기도 CSRF(변경)·Bearer로 동작한다', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(Response.json([item]))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    const repo = new HttpApiKeyRepository(fetcher)
    expect(await repo.list()).toEqual([item])
    await repo.revoke(item.id)
    expect(callsOf(fetcher)[1][1].method).toBe('DELETE')
    expect(callsOf(fetcher)[1][1].headers['X-CSRF-TOKEN']).toBe('n-csrf')
  })
})
