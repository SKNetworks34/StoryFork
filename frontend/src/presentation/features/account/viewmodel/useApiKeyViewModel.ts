import { useCallback, useEffect, useRef, useState } from 'react'

import { appContainer } from '../../../../app/di/container'
import type { ApiKeyItem, IssuedApiKey } from '../../../../domain/entities/apiKey'
import { ApiKeyInputError } from '../../../../domain/usecases/ApiKeyUseCase'

/** 계정 API Key 탭: 목록·발급·원문 1회 표시·폐기. */
export function useApiKeyViewModel() {
  const useCase = appContainer.resolve('apiKeyUseCase')
  const [items, setItems] = useState<ApiKeyItem[] | null>(null)
  const [loadError, setLoadError] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [issued, setIssued] = useState<IssuedApiKey | null>(null)
  const request = useRef(0)

  const reload = useCallback(async () => {
    const id = ++request.current
    setLoadError('')
    try {
      const list = await useCase.list()
      if (id !== request.current) return
      setItems(list)
    } catch (e) {
      if (id !== request.current) return
      setItems(null)
      setLoadError(e instanceof Error ? e.message : 'API Key 목록을 불러오지 못했어요.')
    }
  }, [useCase])

  useEffect(() => { void reload() }, [reload])

  const issue = async (name: string) => {
    setPending(true)
    setError('')
    try {
      const created = await useCase.issue(name)
      setIssued(created)
      await reload()
      return true
    } catch (e) {
      setError(e instanceof ApiKeyInputError || e instanceof Error ? e.message : 'API Key를 발급하지 못했어요.')
      return false
    } finally {
      setPending(false)
    }
  }

  const revoke = async (id: string) => {
    setPending(true)
    setError('')
    try {
      await useCase.revoke(id)
      if (issued?.id === id) setIssued(null)
      await reload()
      return true
    } catch (e) {
      setError(e instanceof Error ? e.message : 'API Key를 폐기하지 못했어요.')
      return false
    } finally {
      setPending(false)
    }
  }

  return {
    items,
    loadError,
    pending,
    error,
    issued,
    clearIssued: () => setIssued(null),
    clearError: () => setError(''),
    retry: () => { void reload() },
    issue,
    revoke,
  }
}
