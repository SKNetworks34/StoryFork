package ai.storyfork.world.mcp

import io.modelcontextprotocol.common.McpTransportContext
import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder

/** Spring context·HTTP 없이 SecurityContext → transport context → 도구의 호출자 전달만 확인한다. */
class WorldMcpAuthTest {
    @AfterEach fun clear() = SecurityContextHolder.clearContext()

    private fun signIn(authentication: Authentication?) {
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = authentication
        SecurityContextHolder.setContext(context)
    }

    // WorldAuthenticationFilter가 만드는 인증과 같은 모양이다: Principal 이름은 회원 UUID.
    @Test fun `the verified member moves into the transport context and survives the request thread`() {
        val id = UUID.randomUUID()
        signIn(UsernamePasswordAuthenticationToken.authenticated("$id", null, listOf(SimpleGrantedAuthority("ROLE_OPERATOR"))))
        val context = mcpCallerContext()

        SecurityContextHolder.clearContext()
        var seen: UUID? = null
        Thread { seen = context.callerUuid() }.also { it.start() }.join()

        assertEquals(id, seen)
    }

    @Test fun `anonymous and unauthenticated requests carry no caller so a user tool fails as 401`() {
        val anonymous = AnonymousAuthenticationToken("key", "anonymousUser", listOf(SimpleGrantedAuthority("ROLE_ANONYMOUS")))
        val notYetVerified = UsernamePasswordAuthenticationToken.unauthenticated("someone", "credentials")
        for ((label, authentication) in mapOf("none" to null, "anonymous" to anonymous, "unauthenticated" to notYetVerified)) {
            signIn(authentication)
            val context = mcpCallerContext()

            val failure = assertThrows(McpToolFailure::class.java) { context.callerUuid() }

            assertSame(McpTransportContext.EMPTY, context, label)
            assertEquals(401, failure.status, label)
            assertEquals("AUTHENTICATION_REQUIRED", failure.code, label)
        }
    }
}
