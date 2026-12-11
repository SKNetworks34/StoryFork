package ai.storyfork.core.auth.service.dto

import java.util.UUID

/**
 * 내부 인증 확인에만 사용하는 최소 회원 식별자·운영 관리자 여부·자격 종류다.
 * `credential`은 `"session"`(JWT·예약 회원 확인) 또는 `"api-key"`(MCP용 API Key).
 */
data class VerifiedMemberResponse(
    val memberId: UUID,
    val operator: Boolean,
    val credential: String = "session",
)
