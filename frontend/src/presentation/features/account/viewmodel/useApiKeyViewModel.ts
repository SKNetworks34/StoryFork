import { useCallback, useEffect, useRef, useState } from 'react'

import { appContainer } from '../../../../app/appContainer'
import type { ApiKeyItem, IssuedApiKey } from '../../../../domain/entities/apiKey'
import type { ApiKeyUseCase } from '../../../../domain/usecases/ApiKeyUseCase'

/** 계정 API Key 탭: 목록·발급·원문 1회 표시·폐기·복사. */
export function useApiKeyViewModel(useCase: ApiKeyUseCase = appContainer.resolve('apiKeyUseCase')) {
  const [items, setItems] = useState<ApiKeyItem[] | null>(null)
  const [loadError, setLoadError] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [revokeError, setRevokeError] = useState('')
  const [issued, setIssued] = useState<IssuedApiKey | null>(null)
  const [copied, setCopied] = useState(false)
  const [copyHint, setCopyHint] = useState('')
  const request = useRef(0)
  const busy = useRef(false)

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
    if (busy.current) return false
    busy.current = true
    setPending(true)
    setError('')
    setCopied(false)
    setCopyHint('')
    try {
      const created = await useCase.issue(name)
      setIssued(created)
      await reload()
      return true
    } catch (e) {
      setError(e instanceof Error ? e.message : 'API Key를 발급하지 못했어요.')
      return false
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  const revoke = async (id: string) => {
    if (busy.current) return false
    busy.current = true
    setPending(true)
    setRevokeError('')
    try {
      await useCase.revoke(id)
      if (issued?.id === id) setIssued(null)
      await reload()
      return true
    } catch (e) {
      setRevokeError(e instanceof Error ? e.message : 'API Key를 폐기하지 못했어요.')
      return false
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  const copyIssued = async () => {
    if (!issued) return
    try {
      await navigator.clipboard.writeText(issued.key)
      setCopied(true)
      setCopyHint('')
    } catch {
      setCopied(false)
      setCopyHint('직접 선택해 복사해 주세요')
      const input = document.getElementById('api-key-once') as HTMLInputElement | null
      input?.select()
    }
  }

  return {
    items,
    loadError,
    pending,
    error,
    revokeError,
    issued,
    copied,
    copyHint,
    clearIssued: () => { setIssued(null); setCopied(false); setCopyHint('') },
    clearRevokeError: () => setRevokeError(''),
    retry: () => { void reload() },
    issue,
    revoke,
    copyIssued,
  }
}
