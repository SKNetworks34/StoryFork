import type { ApiKeyItem, IssuedApiKey } from '../entities/apiKey'

/** Core `/api/v1/me/api-keys` 계약. */
export interface ApiKeyRepository {
  list(signal?: AbortSignal): Promise<ApiKeyItem[]>
  issue(name: string, signal?: AbortSignal): Promise<IssuedApiKey>
  revoke(id: string, signal?: AbortSignal): Promise<void>
}
