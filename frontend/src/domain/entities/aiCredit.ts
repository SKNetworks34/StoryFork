/** 회원이 시작한 AI 호출의 잔액 부족(#9). creditLedger·PayView는 #8 소유라 여기만 둔다. */
export const AI_INSUFFICIENT_CREDIT_MESSAGE = '크레딧이 부족해요. 충전 후 다시 시도해 주세요.'
export const AI_INSUFFICIENT_CREDIT_PAY_PATH = '/me/pay'

/** 서버 409 INSUFFICIENT_CREDIT을 화면 문구로 바꾼다. 해당 아니면 null. */
export function describedInsufficientCredit(error: unknown): Error | null {
  if (!(error instanceof Error) || error.cause !== 'INSUFFICIENT_CREDIT') return null
  return new Error(AI_INSUFFICIENT_CREDIT_MESSAGE, { cause: 'INSUFFICIENT_CREDIT' })
}

/** HTTP JSON 본문의 code가 INSUFFICIENT_CREDIT이면 화면 문구 Error. */
export function insufficientCreditFromBody(value: unknown, fallbackDetail?: string): Error | null {
  const parsed = value && typeof value === 'object' && 'code' in value && (value as { code?: unknown }).code === 'INSUFFICIENT_CREDIT'
  if (!parsed) return null
  return new Error(AI_INSUFFICIENT_CREDIT_MESSAGE, { cause: 'INSUFFICIENT_CREDIT' })
}
