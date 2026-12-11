package ai.storyfork.core.credit.service.dto

import java.time.Instant
import java.util.UUID

data class CreditProductResponse(val code: String, val priceKrw: Int, val credits: Int)

data class CreditPurchaseRequest(val productCode: String?, val orderKey: String?)

data class CreditPurchaseResponse(
    val id: UUID,
    val productCode: String,
    val priceKrw: Int,
    val credits: Int,
    val status: String,
    val orderKey: String,
    val createdAt: Instant,
)
