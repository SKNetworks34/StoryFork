package ai.storyfork.content.auth.service

import ai.storyfork.content._common.exception.ContentFailure
import java.math.BigDecimal
import org.slf4j.LoggerFactory

/**
 * 상한 [limit]을 예약한다. 잔액 부족이 아닌 예약 실패면 같은 키로 해제를 한 번 시도한다.
 * SSE처럼 [charge] 밖에서도 같은 예약 규칙을 쓸 때 호출한다.
 */
internal fun reserveCredit(
    credits: CoreCreditService,
    member: String,
    key: String,
    limit: BigDecimal,
): String =
    try {
        credits.reserve(member, key, limit)
    } catch (error: Exception) {
        if ((error as? ContentFailure)?.code != "INSUFFICIENT_CREDIT") releaseQuietly(credits, member, key)
        throw error
    }

/**
 * 회원 시작 AI 호출의 예약 → 작업 → 정산(실패·취소면 해제)이다. [SerialRunner.paid]와 같다.
 * [work]는 예약 id를 받아 AI를 부르고 확정 금액(크레딧)을 돌려준다.
 */
internal fun <T> charge(
    credits: CoreCreditService,
    member: String,
    key: String,
    limit: BigDecimal,
    work: (reservation: String) -> Pair<T, BigDecimal>,
): T {
    var held = false
    try {
        val reservation = reserveCredit(credits, member, key, limit)
        held = true
        val (result, actual) = work(reservation)
        held = false
        settleQuietly(credits, member, key, actual)
        return result
    } catch (error: Exception) {
        if (held) releaseQuietly(credits, member, key)
        throw error
    }
}

internal fun settleQuietly(credits: CoreCreditService, member: String, key: String, actual: BigDecimal) {
    // ponytail: Core 순간 장애만 1~2회 재시도. 정리 작업 timeout은 가장 긴 AI 작업보다 길게(credit-internal-api).
    if (!retryQuietly(2) { credits.settle(member, key, actual) }) {
        log.warn("credit settle {} failed after retries; releasing", key)
        releaseQuietly(credits, member, key)
    }
}

internal fun releaseQuietly(credits: CoreCreditService, member: String, key: String) {
    if (!retryQuietly(2) { credits.release(member, key) }) {
        log.warn("credit release {} failed after retries", key)
    }
}

/** [attempts]번까지 바로 다시 시도한다(대기 없음). 모두 실패하면 false. */
private fun retryQuietly(attempts: Int, block: () -> Unit): Boolean {
    repeat(attempts) { index ->
        try {
            block()
            return true
        } catch (error: Exception) {
            if (index == attempts - 1) log.warn("credit call attempt {} failed: {}", index + 1, error.toString())
        }
    }
    return false
}

private val log = LoggerFactory.getLogger("ai.storyfork.content.auth.service.CreditCharge")
