package ai.storyfork.core.plan.service

import ai.storyfork.core.auth.repository.MemberRepository
import ai.storyfork.core.credit.domain.CreditKind
import ai.storyfork.core.credit.entity.CreditOrderEntity
import ai.storyfork.core.credit.repository.CreditOrderRepository
import ai.storyfork.core.credit.service.CreditService
import ai.storyfork.core.plan.domain.PlanCatalog
import ai.storyfork.core.plan.entity.MemberPlanEntity
import ai.storyfork.core.plan.repository.MemberPlanRepository
import ai.storyfork.core.plan.service.dto.MemberPlanResponse
import ai.storyfork.core.plan.service.dto.PlanCatalogItemResponse
import ai.storyfork.core.plan.service.dto.PlanSubscribeRequest
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 없는 요금제. 컨트롤러가 400으로 바꾼다. */
class UnknownPlanException(message: String) : IllegalArgumentException(message)

/** 같은·하위 요금제 변경. 컨트롤러가 409 `PLAN_CHANGE_NOT_ALLOWED`로 바꾼다. */
class PlanChangeNotAllowedException(message: String) : RuntimeException(message)

/** 같은 orderKey가 다른 상품에 쓰임. 컨트롤러가 409로 바꾼다. */
class PlanOrderKeyConflictException(message: String) : RuntimeException(message)

/**
 * 요금제 조회·모의 구독. [currentPlan]과 [PlanCatalog]의 MCP 한도는 #12가 쓴다(내부 API는 #12).
 */
@Service
class PlanSubscriptionService(
    private val plans: MemberPlanRepository,
    private val orders: CreditOrderRepository,
    private val credits: CreditService,
    private val members: MemberRepository,
) {
    fun listPlans(): List<PlanCatalogItemResponse> =
        PlanCatalog.ALL.map {
            PlanCatalogItemResponse(it.code, it.name, it.priceKrw, it.credits, it.mcpPerMinute, it.mcpPerDay)
        }

    /** 만료·없음 → free(날짜 null). #12 MCP 한도 조회용으로 공개. */
    @Transactional(readOnly = true)
    fun currentPlan(memberId: UUID, now: Instant = Instant.now()): MemberPlanResponse {
        val row = plans.findById(memberId).orElse(null) ?: return free()
        if (!row.expiresAt.isAfter(now)) return free()
        return MemberPlanResponse(row.plan, row.startedAt, row.expiresAt)
    }

    @Transactional
    fun subscribe(memberId: UUID, request: PlanSubscribeRequest, now: Instant = Instant.now()): MemberPlanResponse {
        val planCode = request.plan?.trim().orEmpty()
        val orderKey = request.orderKey?.trim().orEmpty()
        require(orderKey.isNotEmpty() && orderKey.length <= 80) { "orderKey가 올바르지 않습니다." }
        val target = PlanCatalog.find(planCode) ?: throw UnknownPlanException("알 수 없는 요금제입니다.")
        // 회원 단위 직렬화(free도 member_plan 행이 없을 수 있어 auth_member 잠금).
        members.lockById(memberId)
        val productCode = target.productCode
            ?: throw PlanChangeNotAllowedException("같은 요금제나 하위 요금제는 만료 뒤에만 바꿀 수 있어요.")
        val existingOrder = orders.findByMemberIdAndOrderKey(memberId, orderKey)
        if (existingOrder.isPresent) {
            val order = existingOrder.get()
            if (order.productCode.startsWith("credit-") || order.productCode != productCode) {
                throw PlanOrderKeyConflictException("이미 다른 결제에 쓰인 주문 키예요.")
            }
            val row = plans.findById(memberId).orElse(null)
            if (row != null) return MemberPlanResponse(row.plan, row.startedAt, row.expiresAt)
            return MemberPlanResponse(target.code, order.createdAt, order.createdAt.plus(Duration.ofDays(30)))
        }

        val current = currentPlan(memberId, now)
        val currentRank = PlanCatalog.require(current.plan).rank
        if (target.rank <= currentRank) {
            throw PlanChangeNotAllowedException("같은 요금제나 하위 요금제는 만료 뒤에만 바꿀 수 있어요.")
        }

        if (target.credits > 0) {
            credits.grant(memberId, CreditKind.PURCHASE, BigDecimal(target.credits), now)
        }
        orders.save(
            CreditOrderEntity(
                UUID.randomUUID(), memberId, productCode, target.priceKrw, target.credits, "paid", orderKey, now,
            ),
        )
        val expires = now.plus(Duration.ofDays(30))
        val row = plans.findById(memberId).orElse(null)
        if (row == null) {
            plans.save(MemberPlanEntity(memberId, target.code, now, expires))
        } else {
            row.plan = target.code
            row.startedAt = now
            row.expiresAt = expires
            plans.save(row)
        }
        return MemberPlanResponse(target.code, now, expires)
    }

    private fun free() = MemberPlanResponse("free", null, null)
}
