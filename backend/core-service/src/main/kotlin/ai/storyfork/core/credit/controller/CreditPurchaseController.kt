package ai.storyfork.core.credit.controller

import ai.storyfork.core.credit.service.CreditOrderKeyConflictException
import ai.storyfork.core.credit.service.CreditPurchaseService
import ai.storyfork.core.credit.service.UnknownCreditProductException
import ai.storyfork.core.credit.service.dto.CreditProductResponse
import ai.storyfork.core.credit.service.dto.CreditPurchaseRequest
import ai.storyfork.core.credit.service.dto.CreditPurchaseResponse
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

/** 모의 결제 상품·구매·결제 내역(로그인 회원). */
@RestController
class CreditPurchaseController(private val purchases: CreditPurchaseService) {
    private fun member(jwt: Jwt): UUID = try {
        UUID.fromString(jwt.subject)
    } catch (_: IllegalArgumentException) {
        throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
    }

    /** 충전 상품 목록(코드 상수). */
    @GetMapping("/api/v1/credit-products")
    fun products(@AuthenticationPrincipal jwt: Jwt): List<CreditProductResponse> {
        member(jwt)
        return purchases.products()
    }

    /** 내 결제 내역(최신순). */
    @GetMapping("/api/v1/me/credit-purchases")
    fun list(@AuthenticationPrincipal jwt: Jwt): List<CreditPurchaseResponse> = purchases.list(member(jwt))

    /**
     * 모의 결제 성공 → 주문 paid + PURCHASE 지급. 같은 orderKey는 처음 결과.
     * UNIQUE 위반(동시 요청)은 트랜잭션 밖에서 한 번 재시도한다.
     */
    @PostMapping("/api/v1/me/credit-purchases")
    @ResponseStatus(HttpStatus.CREATED)
    fun purchase(@AuthenticationPrincipal jwt: Jwt, @RequestBody body: CreditPurchaseRequest): CreditPurchaseResponse {
        val me = member(jwt)
        return try {
            purchases.purchase(me, body)
        } catch (_: DataIntegrityViolationException) {
            purchases.purchase(me, body)
        }
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(error: IllegalArgumentException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, error.message.orEmpty()).apply {
                if (error is UnknownCreditProductException) setProperty("code", "UNKNOWN_CREDIT_PRODUCT")
            })

    @ExceptionHandler(CreditOrderKeyConflictException::class)
    fun orderKeyConflict(error: CreditOrderKeyConflictException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.message.orEmpty()).apply {
                setProperty("code", "CREDIT_ORDER_KEY_CONFLICT")
            })
}
