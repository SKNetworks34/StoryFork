package ai.storyfork.core.credit.service

import ai.storyfork.core.credit.domain.CreditKind
import ai.storyfork.core.credit.domain.CreditProducts
import ai.storyfork.core.credit.entity.CreditOrderEntity
import ai.storyfork.core.credit.repository.CreditOrderRepository
import ai.storyfork.core.credit.service.dto.CreditProductResponse
import ai.storyfork.core.credit.service.dto.CreditPurchaseRequest
import ai.storyfork.core.credit.service.dto.CreditPurchaseResponse
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 없는 충전 상품. 컨트롤러가 400으로 바꾼다. */
class UnknownCreditProductException(message: String) : IllegalArgumentException(message)

/** 같은 orderKey가 다른 상품에 쓰임. 컨트롤러가 409로 바꾼다. */
class CreditOrderKeyConflictException(message: String) : RuntimeException(message)

/** 모의 결제: 주문 paid 저장과 PURCHASE 지급을 같은 트랜잭션에서 한다. orderKey로 멱등. */
@Service
class CreditPurchaseService(
    private val orders: CreditOrderRepository,
    private val credits: CreditService,
) {
    fun products(): List<CreditProductResponse> =
        CreditProducts.ALL.map { CreditProductResponse(it.code, it.priceKrw, it.credits) }

    @Transactional(readOnly = true)
    fun list(memberId: UUID): List<CreditPurchaseResponse> =
        orders.findByMemberIdOrderByCreatedAtDesc(memberId).map { it.toResponse() }

    @Transactional
    fun purchase(memberId: UUID, request: CreditPurchaseRequest, now: Instant = Instant.now()): CreditPurchaseResponse {
        val productCode = request.productCode?.trim().orEmpty()
        val orderKey = request.orderKey?.trim().orEmpty()
        require(orderKey.isNotEmpty() && orderKey.length <= 80) { "orderKey가 올바르지 않습니다." }
        val product = CreditProducts.find(productCode)
            ?: throw UnknownCreditProductException("알 수 없는 충전 상품입니다.")
        val existing = orders.findByMemberIdAndOrderKey(memberId, orderKey)
        if (existing.isPresent) {
            val order = existing.get()
            if (order.productCode != product.code) {
                throw CreditOrderKeyConflictException("이미 다른 결제에 쓰인 주문 키예요.")
            }
            return order.toResponse()
        }
        credits.grant(memberId, CreditKind.PURCHASE, BigDecimal(product.credits), now)
        return orders.save(
            CreditOrderEntity(UUID.randomUUID(), memberId, product.code, product.priceKrw, product.credits, "paid", orderKey, now),
        ).toResponse()
    }

    private fun CreditOrderEntity.toResponse() =
        CreditPurchaseResponse(id, productCode, priceKrw, credits, status, orderKey, createdAt)
}
