package ai.storyfork.world

import ai.storyfork.world.auth.config.OPERATOR_AUTHORITY
import ai.storyfork.world.auth.config.OPERATOR_READING_HEADER
import ai.storyfork.world.auth.config.operatorReading
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

class OperatorReadingPortTest {
    @AfterEach fun clear() {
        SecurityContextHolder.clearContext()
        RequestContextHolder.resetRequestAttributes()
    }

    private fun request(method: String, path: String, header: String? = null) {
        val req = MockHttpServletRequest(method, path)
        if (header != null) req.addHeader(OPERATOR_READING_HEADER, header)
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(req))
    }

    @Test fun `content-port GET with operator header is operator reading`() {
        request("GET", "/internal/v1/content-port/world-studios/x/draft", "true")
        assertTrue(operatorReading())
    }

    @Test fun `content-port POST ignores operator header`() {
        request("POST", "/internal/v1/content-port/world-studios/x/save", "true")
        assertFalse(operatorReading())
    }

    @Test fun `public path needs ROLE_OPERATOR on GET`() {
        request("GET", "/api/v1/world-studios/x")
        assertFalse(operatorReading())
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken.authenticated("m", null, listOf(SimpleGrantedAuthority(OPERATOR_AUTHORITY)))
        assertTrue(operatorReading())
    }
}
