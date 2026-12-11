package ai.storyfork.core.auth.service.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class ApiKeyCreateRequest(
    @field:NotBlank @field:Size(max = 50) val name: String,
)

/** 발급 응답. key 원문은 이 응답에만 실리고 이후 조회에는 없다. */
data class ApiKeyIssuedResponse(
    val id: UUID,
    val name: String,
    val prefix: String,
    val createdAt: Instant,
    val key: String,
)

/** 목록 항목. 원문·해시는 없다. */
data class ApiKeyItemResponse(
    val id: UUID,
    val name: String,
    val prefix: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
)
