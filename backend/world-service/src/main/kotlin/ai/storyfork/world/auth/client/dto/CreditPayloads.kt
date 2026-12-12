package ai.storyfork.world.auth.client.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import java.math.BigDecimal

/** Core 크레딧 내부 API 요청·응답(docs/design/credit-internal-api.md). Content와 같은 계약이다. */
data class CreditReservePayload(val memberId: String, val operationKey: String, val amount: BigDecimal)
data class CreditSettlePayload(val memberId: String, val operationKey: String, val actual: BigDecimal)
data class CreditReleasePayload(val memberId: String, val operationKey: String)

@JsonIgnoreProperties(ignoreUnknown = true)
data class CreditReservationResponse(
    val id: String, val operationKey: String, val status: String,
    val reservedAmount: BigDecimal, val settledAmount: BigDecimal?,
)
