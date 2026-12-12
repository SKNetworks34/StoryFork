package ai.storyfork.world.auth

import ai.storyfork.world.auth.client.CoreAuthClient
import ai.storyfork.world.auth.client.dto.NicknamesPayload
import ai.storyfork.world.auth.client.dto.NicknamesResponse
import ai.storyfork.world.auth.client.VerifiedMemberResponse
import ai.storyfork.world.auth.config.WorldAuthenticationFilter
import ai.storyfork.world.auth.service.CoreAuthVerificationService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.json.JsonMapper

/** Servlet 대역만 사용한다. Spring context·HTTP·DB 없음. */
class WorldAuthenticationFilterTest {
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `missing authorization continues anonymously without calling Core`() {
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        `when`(request.getHeader("Authorization")).thenReturn(null)
        val client = mock(CoreAuthClient::class.java)

        try {
            WorldAuthenticationFilter(CoreAuthVerificationService(client), mapper)
                .doFilter(request, response, chain)
            verify(chain).doFilter(request, response)
            verifyNoInteractions(client)
            assertNull(SecurityContextHolder.getContext().authentication)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }

    @Test
    fun `Core 401 stops the chain with WWW-Authenticate`() {
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        `when`(request.getHeader("Authorization")).thenReturn("Bearer opaque")
        `when`(response.writer).thenReturn(PrintWriter(StringWriter()))
        val client = object : CoreAuthClient {
            override fun verify(authorization: String): VerifiedMemberResponse {
                throw HttpClientErrorException(HttpStatus.UNAUTHORIZED)
            }
            override fun nicknames(request: NicknamesPayload) = NicknamesResponse(emptyMap())
            override fun reserveCredit(request: ai.storyfork.world.auth.client.dto.CreditReservePayload) = error("credit unused")
            override fun settleCredit(request: ai.storyfork.world.auth.client.dto.CreditSettlePayload) = error("credit unused")
            override fun releaseCredit(request: ai.storyfork.world.auth.client.dto.CreditReleasePayload) = error("credit unused")
        }

        try {
            WorldAuthenticationFilter(CoreAuthVerificationService(client), mapper)
                .doFilter(request, response, chain)
            verify(response).setStatus(401)
            verify(response).setHeader("WWW-Authenticate", "Bearer")
            verifyNoInteractions(chain)
            assertNull(SecurityContextHolder.getContext().authentication)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }

    @Test
    fun `verified member becomes the principal for the request`() {
        val id = UUID.randomUUID()
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        `when`(request.getHeader("Authorization")).thenReturn("Bearer opaque")
        var seen: String? = null
        doAnswer {
            seen = SecurityContextHolder.getContext().authentication?.name
            null
        }.`when`(chain).doFilter(request, response)
        val client = object : CoreAuthClient {
            override fun verify(authorization: String) = VerifiedMemberResponse(id, false)
            override fun nicknames(request: NicknamesPayload) = NicknamesResponse(emptyMap())
            override fun reserveCredit(request: ai.storyfork.world.auth.client.dto.CreditReservePayload) = error("credit unused")
            override fun settleCredit(request: ai.storyfork.world.auth.client.dto.CreditSettlePayload) = error("credit unused")
            override fun releaseCredit(request: ai.storyfork.world.auth.client.dto.CreditReleasePayload) = error("credit unused")
        }

        try {
            WorldAuthenticationFilter(CoreAuthVerificationService(client), mapper)
                .doFilter(request, response, chain)
            assertEquals(id.toString(), seen)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }

    @Test
    fun `api-key credential is rejected with 401`() {
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        `when`(request.getHeader("Authorization")).thenReturn("Bearer sfk_test")
        `when`(response.writer).thenReturn(PrintWriter(StringWriter()))
        val client = object : CoreAuthClient {
            override fun verify(authorization: String) =
                VerifiedMemberResponse(UUID.randomUUID(), false, "api-key")
            override fun nicknames(request: NicknamesPayload) = NicknamesResponse(emptyMap())
            override fun reserveCredit(request: ai.storyfork.world.auth.client.dto.CreditReservePayload) = error("unused")
            override fun settleCredit(request: ai.storyfork.world.auth.client.dto.CreditSettlePayload) = error("unused")
            override fun releaseCredit(request: ai.storyfork.world.auth.client.dto.CreditReleasePayload) = error("unused")
        }
        try {
            WorldAuthenticationFilter(CoreAuthVerificationService(client), mapper)
                .doFilter(request, response, chain)
            verify(response).setStatus(401)
            verifyNoInteractions(chain)
            assertNull(SecurityContextHolder.getContext().authentication)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }
}
