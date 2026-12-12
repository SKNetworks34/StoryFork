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
    private val service = AuthVerificationService(members, mock(ApiKeyRepository::class.java), AuthTokenHelper(), mock(JwtDecoder::class.java), "", "", world)

    @Test fun `world service token opens verify and nicknames only`() {
        assertTrue(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, world, service))
        assertTrue(isTrustedInternalCaller("/internal/v1/members/nicknames", null, null, world, service))
        // 크레딧·운영 전용 경로는 같은 world 토큰으로 403(거절).
        for (path in listOf(
            "/internal/v1/credits/reservations",
            "/internal/v1/credits/reservations/settle",
            "/internal/v1/credits/reservations/release",
            "/internal/v1/ai-rate-limit/acquire",
            "/internal/v1/mcp-rate-limit/acquire",
            "/internal/v1/members/admins",
            "/internal/v1/credits/members/x",
            "/internal/v1/credits/balances",
        )) {
            assertFalse(isTrustedInternalCaller(path, null, null, world, service), path)
        }
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, null, service))
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, "", service))
        assertFalse(isTrustedInternalCaller("/internal/v1/auth/verify", null, null, "short", service))
    }
}
