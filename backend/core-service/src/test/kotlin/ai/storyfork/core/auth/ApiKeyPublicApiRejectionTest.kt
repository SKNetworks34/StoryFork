package ai.storyfork.core.auth

import ai.storyfork.core.auth.config.AuthSecurityConfig
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.JwtException

/** Core 공개 API는 oauth2 JWT만 받으므로 sfk_ Bearer는 디코더 단계에서 거절된다. */
class ApiKeyPublicApiRejectionTest {
    @Test
    fun `sfk API Key는 JWT 디코더가 거절한다`() {
        val secret = ByteArray(32) { 7 }
        val decoder = AuthSecurityConfig().jwtDecoder(
            AuthSecurityConfig().signingKey(Base64.getEncoder().encodeToString(secret)),
        )
        assertThrows(JwtException::class.java) {
            decoder.decode("sfk_" + "C".repeat(43))
        }
    }
}
