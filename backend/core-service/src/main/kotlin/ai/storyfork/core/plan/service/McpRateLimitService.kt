package ai.storyfork.core.plan.service

import ai.storyfork.core.credit.domain.TokenBucket
import ai.storyfork.core.plan.domain.PlanCatalog
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.stereotype.Service

/** [McpRateLimitService.tryAcquire] 결과. 거절이면 한도를 쓰지 않는다. */
sealed interface McpRateLimitDecision {
    data object Allowed : McpRateLimitDecision
    data class Limited(val retryAfter: Duration) : McpRateLimitDecision {
        val retryAfterSeconds: Long get() = maxOf(1L, (retryAfter.toMillis() + 999) / 1000)
    }
}

/**
 * MCP API Key 호출의 요금제별 분당·일당 한도.
 * [PlanSubscriptionService.currentPlan]과 [PlanCatalog] 값을 그대로 쓴다. 일 한도는 KST 자정 기준.
 *
 * ponytail: 버킷·일 카운터는 Core 인스턴스 메모리만. 재시작하면 풀리고 인스턴스를 늘리면 한도가 나뉜다.
 * 알림 SSE와 같이 단일 인스턴스 전제. 늘리기 전에 공유 저장소로 옮긴다.
 */
@Service
class McpRateLimitService(private val plans: PlanSubscriptionService) {
    private val lock = Any()
    private val minutes = HashMap<UUID, TokenBucket>()
    private val days = HashMap<UUID, DayCount>()

    private data class DayCount(val day: LocalDate, var used: Int)

    fun tryAcquire(memberId: UUID, now: Instant = Instant.now()): McpRateLimitDecision {
        val plan = PlanCatalog.require(plans.currentPlan(memberId, now).plan)
        val day = kstDay(now)
        synchronized(lock) {
            val daily = days[memberId]
            val usedToday = if (daily != null && daily.day == day) daily.used else 0
            if (usedToday >= plan.mcpPerDay) {
                return McpRateLimitDecision.Limited(untilNextKstMidnight(now))
            }
            val capacity = plan.mcpPerMinute.toDouble()
            val bucket = minutes[memberId]
            val mine = if (bucket == null || bucket.capacity != capacity) {
                TokenBucket(capacity, capacity / 60.0, now).also { minutes[memberId] = it }
            } else {
                bucket
            }
            val wait = mine.waitFor(1.0, now)
            if (!wait.isZero) return McpRateLimitDecision.Limited(wait)
            mine.take(1.0, now)
            if (daily == null || daily.day != day) {
                days[memberId] = DayCount(day, 1)
            } else {
                daily.used += 1
            }
            if (minutes.size > PURGE_THRESHOLD) {
                minutes.entries.removeIf { (_, b) -> b.isFull(now) }
            }
            if (days.size > PURGE_THRESHOLD) {
                days.entries.removeIf { (_, d) -> d.day != day }
            }
            return McpRateLimitDecision.Allowed
        }
    }

    /** 오늘(KST) 사용 수. 읽기만 하며 한도를 쓰지 않는다. */
    fun usedToday(memberId: UUID, now: Instant = Instant.now()): Int {
        val day = kstDay(now)
        synchronized(lock) {
            val daily = days[memberId] ?: return 0
            return if (daily.day == day) daily.used else 0
        }
    }

    private fun kstDay(now: Instant): LocalDate = now.atZone(KST).toLocalDate()

    private fun untilNextKstMidnight(now: Instant): Duration {
        val next = now.atZone(KST).toLocalDate().plusDays(1).atStartOfDay(KST).toInstant()
        return Duration.between(now, next).coerceAtLeast(Duration.ofSeconds(1))
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        const val PURGE_THRESHOLD = 10_000
    }
}
