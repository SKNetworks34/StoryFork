package ai.storyfork.world

import ai.storyfork.world.auth.config.OPERATOR_AUTHORITY
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.lockAccessible
import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** 운영자는 GET·HEAD 열람일 때만 lockLive, 쓰기는 lockOwned(소유자 조건). */
class StudioWorldLockAccessibleTest {
    private val worlds = mock(StudioWorldRepository::class.java)
    private val world = UUID.randomUUID()
    private val admin = UUID.randomUUID()
    private val row = StudioWorld(id = world, ownerSubject = UUID.randomUUID())

    @AfterEach fun clear() {
        SecurityContextHolder.clearContext()
        RequestContextHolder.resetRequestAttributes()
    }

    private fun signIn(operator: Boolean, method: String) {
        val authorities = if (operator) listOf(SimpleGrantedAuthority(OPERATOR_AUTHORITY)) else emptyList()
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken.authenticated(admin.toString(), null, authorities)
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(MockHttpServletRequest(method, "/api/v1/world-studios/$world")))
    }

    @Test fun `an operator locks another author's world without the owner condition`() {
        signIn(operator = false, method = "GET")
        `when`(worlds.lockOwned(world, admin)).thenReturn(row)
        assertSame(row, worlds.lockAccessible(world, admin))
        verify(worlds).lockOwned(world, admin)

        signIn(operator = true, method = "GET")
        `when`(worlds.lockLive(world)).thenReturn(row)
        assertSame(row, worlds.lockAccessible(world, admin))
        verify(worlds).lockLive(world)
        verifyNoMoreInteractions(worlds)
    }

    @Test fun `an operator write still uses the owner lock so foreign worlds stay 404`() {
        signIn(operator = true, method = "PUT")
        `when`(worlds.lockOwned(world, admin)).thenReturn(null)
        assertSame(null, worlds.lockAccessible(world, admin))
        verify(worlds).lockOwned(world, admin)
        verifyNoMoreInteractions(worlds)
    }
}
