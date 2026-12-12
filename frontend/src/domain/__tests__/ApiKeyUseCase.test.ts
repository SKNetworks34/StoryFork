import { describe, expect, it, vi } from 'vitest'

import type { ApiKeyRepository } from '../repositories/ApiKeyRepository'
import { ApiKeyInputError, ApiKeyUseCase } from '../usecases/ApiKeyUseCase'

const issued = { id: '1', name: 'mcp', prefix: 'sfk_abcd', createdAt: '2026-01-01T00:00:00Z', lastUsedAt: null, key: 'sfk_abcdXXXX' }

const repo = () => ({
  list: vi.fn(async () => [{ id: '1', name: 'mcp', prefix: 'sfk_abcd', createdAt: '2026-01-01T00:00:00Z', lastUsedAt: null }]),
  issue: vi.fn(async () => issued),
  revoke: vi.fn(async () => {}),
}) satisfies ApiKeyRepository

describe('ApiKeyUseCase', () => {
  it('이름은 앞뒤 공백을 지우고 서버에 보낸다', async () => {
    const r = repo()
    await new ApiKeyUseCase(r).issue('  Cursor  ')
    expect(r.issue).toHaveBeenCalledWith('Cursor', undefined)
  })

  it('비어 있거나 50자를 넘는 이름은 서버에 보내지 않는다', async () => {
    const r = repo()
    const useCase = new ApiKeyUseCase(r)
    await expect(useCase.issue('')).rejects.toBeInstanceOf(ApiKeyInputError)
    await expect(useCase.issue('   ')).rejects.toBeInstanceOf(ApiKeyInputError)
    await expect(useCase.issue('x'.repeat(51))).rejects.toThrow('50자')
    await useCase.issue(` ${'x'.repeat(50)} `)
    expect(r.issue).toHaveBeenCalledTimes(1)
  })

  it('목록·발급·폐기의 취소 신호를 저장소에 넘긴다', async () => {
    const r = repo()
    const useCase = new ApiKeyUseCase(r)
    const signal = new AbortController().signal
    await useCase.list(signal)
    await useCase.issue('a', signal)
    await useCase.revoke('1', signal)
    expect(r.list).toHaveBeenCalledWith(signal)
    expect(r.issue).toHaveBeenCalledWith('a', signal)
    expect(r.revoke).toHaveBeenCalledWith('1', signal)
  })
})
