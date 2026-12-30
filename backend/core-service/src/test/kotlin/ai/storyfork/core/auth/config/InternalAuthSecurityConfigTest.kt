package ai.storyfork.core.auth.config

import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.repository.MemberRepository
import ai.storyfork.core.auth.service.AuthVerificationService
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.security.oauth2.jwt.JwtDecoder

class InternalAuthSecurityConfigTest {
    private val members = mock(MemberRepository::class.java)
    private val world = "test-only-world-service-credential-32b"
    private val ai = "test-only-ai-service-credential-32-byte"
    private val service = AuthVerificationService(members, mock(ApiKeyRepository::class.java), AuthTokenHelper(), mock(JwtDecoder::class.java), "", "", world, ai)

    @Test fun `world service token opens verify nicknames and credit reservations only`() {
        assertTrue(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, world, null, service))
        assertTrue(isTrustedInternalCaller("/internal/v1/members/nicknames", null, null, world, null, service))
        // World의 설정집 AI(검토·초기 분석·문서 채우기)가 회원 크레딧을 예약·정산·해제한다(#9).
        for (path in listOf(
            "/internal/v1/credits/reservations",
            "/internal/v1/credits/reservations/settle",
            "/internal/v1/credits/reservations/release",
        )) {
            assertTrue(isTrustedInternalCaller(path, null, null, world, null, service), path)
        }
        // 속도 제한·운영 전용 경로는 같은 world 토큰으로 403(거절).
        for (path in listOf(
            "/internal/v1/ai-rate-limit/acquire",
            "/internal/v1/mcp-rate-limit/acquire",
            "/internal/v1/members/admins",
            "/internal/v1/credits/members/x",
            "/internal/v1/credits/balances",
        )) {
            assertFalse(isTrustedInternalCaller(path, null, null, world, null, service), path)
        }
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, null, null, service))
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, "", null, service))
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, "short", null, service))
    }

    @Test fun `AI service token opens verify and credit reservations only`() {
        // 집필 채팅 SSE(DEC-73): 회원 확인과 예약·정산·해제 네 경로만.
        for (path in listOf(
            "/internal/v1/auth/verify",
            "/internal/v1/credits/reservations",
            "/internal/v1/credits/reservations/settle",
            "/internal/v1/credits/reservations/release",
        )) {
            assertTrue(isTrustedInternalCaller(path, null, null, null, ai, service), path)
            assertFalse(isTrustedInternalCaller(path, null, null, null, "short", service), path)
            assertFalse(isTrustedInternalCaller(path, null, null, null, world, service), path)
        }
        for (path in listOf(
            "/internal/v1/auth/verify/",
            "/internal/v1/auth/verify-scheduled-member",
            "/internal/v1/members/nicknames",
            "/internal/v1/members",
            "/internal/v1/members/admins",
            "/internal/v1/ai-rate-limit/acquire",
            "/internal/v1/mcp-rate-limit/acquire",
            "/internal/v1/credits/balances",
            "/internal/v1/credits/members/x/grants",
        )) {
            assertFalse(isTrustedInternalCaller(path, null, null, null, ai, service), path)
        }
    }
}
