package ai.storyfork.content.auth.service

import ai.storyfork.content._common.exception.ContentFailure
import java.math.BigDecimal
import org.slf4j.LoggerFactory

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
        val reservation = try {
            credits.reserve(member, key, limit)
        } catch (error: Exception) {
            if ((error as? ContentFailure)?.code != "INSUFFICIENT_CREDIT") releaseQuietly(credits, member, key)
            throw error
        }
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
    try {
        credits.settle(member, key, actual)
    } catch (error: Exception) {
        log.warn("credit settle {} failed; releasing: {}", key, error.toString())
        releaseQuietly(credits, member, key)
    }
}

internal fun releaseQuietly(credits: CoreCreditService, member: String, key: String) {
    try {
        credits.release(member, key)
    } catch (error: Exception) {
        log.warn("credit release {} failed: {}", key, error.toString())
    }
}

private val log = LoggerFactory.getLogger("ai.storyfork.content.auth.service.CreditCharge")
