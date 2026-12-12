import { API_KEY_NAME_MAX, type ApiKeyItem, type IssuedApiKey } from '../entities/apiKey'
import type { ApiKeyRepository } from '../repositories/ApiKeyRepository'

/** 서버에 보내기 전에 걸러 낸 입력 오류. 문구를 그대로 화면에 보여도 됩니다. */
export class ApiKeyInputError extends Error {}

/** 계정 > API Key: 발급·목록·폐기(MCP 접속용). */
export class ApiKeyUseCase {
  private readonly repository: ApiKeyRepository
  constructor(repository: ApiKeyRepository) { this.repository = repository }

  list(signal?: AbortSignal): Promise<ApiKeyItem[]> { return this.repository.list(signal) }

  issue(name: string, signal?: AbortSignal): Promise<IssuedApiKey> {
    const trimmed = name.trim()
    if (!trimmed) return Promise.reject(new ApiKeyInputError('이름을 입력해 주세요.'))
    if (trimmed.length > API_KEY_NAME_MAX) {
      return Promise.reject(new ApiKeyInputError(`이름은 ${API_KEY_NAME_MAX}자까지 쓸 수 있어요.`))
    }
    return this.repository.issue(trimmed, signal)
  }

  revoke(id: string, signal?: AbortSignal): Promise<void> { return this.repository.revoke(id, signal) }
}
