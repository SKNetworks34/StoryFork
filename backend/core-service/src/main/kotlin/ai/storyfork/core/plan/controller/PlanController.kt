package ai.storyfork.core.plan.controller

import ai.storyfork.core.plan.service.McpRateLimitService
import ai.storyfork.core.plan.service.PlanChangeNotAllowedException
import ai.storyfork.core.plan.service.PlanOrderKeyConflictException
import ai.storyfork.core.plan.service.PlanSubscriptionService
import ai.storyfork.core.plan.service.UnknownPlanException
import ai.storyfork.core.plan.service.dto.MemberPlanResponse
import ai.storyfork.core.plan.service.dto.PlanCatalogItemResponse
import ai.storyfork.core.plan.service.dto.PlanSubscribeRequest
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** 요금제 표·내 요금제·모의 구독(로그인 회원). */
@RestController
class PlanController(
    private val subscriptions: PlanSubscriptionService,
    private val mcpRateLimits: McpRateLimitService,
) {
    private fun member(jwt: Jwt): UUID = try {
        UUID.fromString(jwt.subject)
    } catch (_: IllegalArgumentException) {
        throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
    }

    /** 요금제 비교 표(코드 상수). */
    @GetMapping("/api/v1/plans")
    fun plans(@AuthenticationPrincipal jwt: Jwt): List<PlanCatalogItemResponse> {
        member(jwt)
        return subscriptions.listPlans()
    }

    /** 현재 요금제(만료면 free)와 오늘 MCP 사용 수. */
    @GetMapping("/api/v1/me/plan")
    fun me(@AuthenticationPrincipal jwt: Jwt): MemberPlanResponse {
        val id = member(jwt)
        val current = subscriptions.currentPlan(id)
        return current.copy(mcpUsedToday = mcpRateLimits.usedToday(id))
    }

    /**
     * 모의 구독. 상위만 허용, orderKey 멱등.
     * UNIQUE 위반(동시 요청)은 트랜잭션 밖에서 한 번 재시도한다.
     */
    @PostMapping("/api/v1/me/plan-subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    fun subscribe(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestBody body: PlanSubscribeRequest,
    ): MemberPlanResponse {
        val me = member(jwt)
        val plan = try {
            subscriptions.subscribe(me, body)
        } catch (_: DataIntegrityViolationException) {
            subscriptions.subscribe(me, body)
        }
        return plan.copy(mcpUsedToday = mcpRateLimits.usedToday(me))
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(error: IllegalArgumentException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, error.message.orEmpty()).apply {
                if (error is UnknownPlanException) setProperty("code", "UNKNOWN_PLAN")
            })

    @ExceptionHandler(PlanChangeNotAllowedException::class)
    fun notAllowed(error: PlanChangeNotAllowedException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.message.orEmpty()).apply {
                setProperty("code", "PLAN_CHANGE_NOT_ALLOWED")
            })

    @ExceptionHandler(PlanOrderKeyConflictException::class)
    fun orderKeyConflict(error: PlanOrderKeyConflictException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.message.orEmpty()).apply {
                setProperty("code", "PLAN_ORDER_KEY_CONFLICT")
            })
}
