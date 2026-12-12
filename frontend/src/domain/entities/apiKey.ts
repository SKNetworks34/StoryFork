/** 계정 MCP API Key. 원문은 발급 직후 한 번만 있다. */
export type ApiKeyItem = {
  id: string
  name: string
  prefix: string
  createdAt: string
  lastUsedAt: string | null
}

export type IssuedApiKey = ApiKeyItem & { key: string }

export const API_KEY_NAME_MAX = 50
