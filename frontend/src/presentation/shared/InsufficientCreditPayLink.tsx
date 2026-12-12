import { Go } from './Go'
import { PAY_PATH } from '../../domain/entities/aiCredit'

/** Error.cause === INSUFFICIENT_CREDIT일 때 `/me/pay` 충전 링크. WritingChat 방식 재사용. */
export function InsufficientCreditPayLink({ show }: { show: boolean }) {
  if (!show) return null
  return <>{' '}<Go to={PAY_PATH}>충전하기</Go></>
}
