// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { ApiKeyUseCase } from '../../../../domain/usecases/ApiKeyUseCase'
import { useApiKeyViewModel } from './useApiKeyViewModel'

const item = {
  id: '11111111-1111-1111-1111-111111111111',
  name: 'Cursor',
  prefix: 'sfk_abcd',
  createdAt: '2026-12-01T00:00:00Z',
  lastUsedAt: null as string | null,
}
const issued = { ...item, key: 'sfk_abcdXXXXYYYY' }

function mount(repo: { list?: ReturnType<typeof vi.fn>; issue?: ReturnType<typeof vi.fn>; revoke?: ReturnType<typeof vi.fn> } = {}) {
  const r = {
    list: vi.fn(async () => [item]),
    issue: vi.fn(async () => issued),
    revoke: vi.fn(async () => {}),
    ...repo,
  }
  const useCase = new ApiKeyUseCase(r as never)
  return { repo: r, ...renderHook(() => useApiKeyViewModel(useCase)) }
}

afterEach(() => cleanup())

describe('useApiKeyViewModel', () => {
  it('발급 성공 시 원문을 1회 보여주고 목록을 다시 읽는다', async () => {
    const { result, repo } = mount()
    await waitFor(() => expect(result.current.items).toEqual([item]))
    const listCalls = repo.list.mock.calls.length
    await act(async () => { expect(await result.current.issue('Cursor')).toBe(true) })
    expect(result.current.issued).toEqual(issued)
    expect(repo.list.mock.calls.length).toBeGreaterThan(listCalls)
  })

  it('busy 중이면 두 번째 발급·폐기를 막는다', async () => {
    let release!: () => void
    const gate = new Promise<typeof issued>((resolve) => { release = () => resolve(issued) })
    const { result, repo } = mount({ issue: vi.fn(() => gate) })
    await waitFor(() => expect(result.current.items).toEqual([item]))
    let first!: Promise<unknown>
    await act(async () => { first = result.current.issue('a') })
    await waitFor(() => expect(result.current.pending).toBe(true))
    await act(async () => { expect(await result.current.issue('b')).toBe(false) })
    expect(repo.issue).toHaveBeenCalledTimes(1)
    release()
    await act(async () => { await first })
  })

  it('실패 문구는 서버 메시지 또는 한국어 고정이다', async () => {
    const { result } = mount({
      issue: vi.fn(async () => { throw new Error('한도를 넘었어요.') }),
    })
    await waitFor(() => expect(result.current.items).toEqual([item]))
    await act(async () => { expect(await result.current.issue('a')).toBe(false) })
    expect(result.current.error).toBe('한도를 넘었어요.')
  })

  it('발급 실패 뒤 revokeError는 비어 있고 error만 남는다', async () => {
    const { result } = mount({
      issue: vi.fn(async () => { throw new Error('한도를 넘었어요.') }),
    })
    await waitFor(() => expect(result.current.items).toEqual([item]))
    await act(async () => { expect(await result.current.issue('a')).toBe(false) })
    expect(result.current.error).toBe('한도를 넘었어요.')
    expect(result.current.revokeError).toBe('')
  })

  it('폐기 실패는 revokeError에만 남고 clearRevokeError로 비운다', async () => {
    const { result } = mount({
      revoke: vi.fn(async () => { throw new Error('폐기하지 못했어요.') }),
    })
    await waitFor(() => expect(result.current.items).toEqual([item]))
    await act(async () => { expect(await result.current.revoke(item.id)).toBe(false) })
    expect(result.current.revokeError).toBe('폐기하지 못했어요.')
    expect(result.current.error).toBe('')
    act(() => { result.current.clearRevokeError() })
    expect(result.current.revokeError).toBe('')
  })

  it('발급 시 복사 상태를 초기화하고, 복사 핸들러가 클립보드를 쓴다', async () => {
    const writeText = vi.fn(async () => {})
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } })
    const { result } = mount()
    await waitFor(() => expect(result.current.items).toEqual([item]))
    await act(async () => { expect(await result.current.issue('Cursor')).toBe(true) })
    await act(async () => { await result.current.copyIssued() })
    expect(writeText).toHaveBeenCalledWith(issued.key)
    expect(result.current.copied).toBe(true)
    await act(async () => { expect(await result.current.issue('Other')).toBe(true) })
    expect(result.current.copied).toBe(false)
  })
})
