package ai.storyfork.content.work

import ai.storyfork.content._common.exception.ContentExceptionHandler
import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.work.controller.WorkWorldController
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.work.service.dto.WorkWorldLinkRequest
import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import ai.storyfork.content.world.controller.WorldStudioExceptionHandler
import ai.storyfork.content.world.service.dto.InheritedWorldResponse
import ai.storyfork.content.world.service.dto.ReaderWorldCardListResponse
import java.security.Principal
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice

/** 세계관-소설 연결(DEC-46)의 HTTP 조립: 연결·독자 위키 경로다. 서비스는 대역이다. */
class WorkWorldControllerTest {
    private val links = mock(WorkWorldService::class.java)
    private val works = WorkWorldController(links)
    private val owner = UUID.randomUUID()
    private val principal = Principal { owner.toString() }
    private val world = UUID.randomUUID()

    @Test fun `link and unlink hand the signed-in member and the body's world to the service, and reader cards pass upto as sent`() {
        `when`(links.link("work", owner.toString(), world)).thenReturn(WorkWorldLinkResponse("work", world))
        `when`(links.link("work", owner.toString(), null)).thenReturn(WorkWorldLinkResponse("work", null))
        val cards = ReaderWorldCardListResponse("work", world, 3)
        `when`(links.readerCardList("work", "3")).thenReturn(cards)

        assertEquals(WorkWorldLinkResponse("work", world), works.link("work", principal, WorkWorldLinkRequest(world)))
        assertEquals(WorkWorldLinkResponse("work", null), works.link("work", principal, WorkWorldLinkRequest()))
        assertSame(cards, works.readerCards("work", "3"))
    }

    @Test fun `conditional sample linking fails if another world was linked`() {
        `when`(links.linkIfUnlinked("work", owner.toString(), world)).thenReturn(true, false)
        val request = WorkWorldLinkRequest(world, onlyIfUnlinked = true)
        assertEquals(WorkWorldLinkResponse("work", world), works.link("work", principal, request))
        val conflict = assertThrows(ContentFailure::class.java) { works.link("work", principal, request) }
        assertEquals(409, conflict.status)
        assertEquals("WORLD_LINK_CHANGED", conflict.code)
        verify(links, never()).link("work", owner.toString(), world)
    }

    @Test fun `the inherited world is read for the signed-in member with upto as sent`() {
        val inherited = InheritedWorldResponse("fork", world, 2)
        `when`(links.inheritedWorld("fork", owner.toString(), "2")).thenReturn(inherited)

        assertSame(inherited, works.inheritedWorld("fork", principal, "2"))
    }

    @Test fun `routes are the contract paths in the package the content error handler covers`() {
        fun method(name: String) = WorkWorldController::class.java.methods.first { it.name == name }
        assertEquals(listOf("/api/v1"), AnnotatedElementUtils.findMergedAnnotation(WorkWorldController::class.java, RequestMapping::class.java)!!.value.toList())
        assertEquals(listOf("/works/{id}/world-studio"), AnnotatedElementUtils.findMergedAnnotation(method("link"), PutMapping::class.java)!!.value.toList())
        assertEquals(listOf("/public/works/{id}/world-cards"), AnnotatedElementUtils.findMergedAnnotation(method("readerCards"), GetMapping::class.java)!!.value.toList())
        assertEquals(listOf("/works/{id}/inherited-world"), AnnotatedElementUtils.findMergedAnnotation(method("inheritedWorld"), GetMapping::class.java)!!.value.toList())
        assertTrue(WorkWorldController::class.java.packageName in AnnotatedElementUtils.findMergedAnnotation(ContentExceptionHandler::class.java, RestControllerAdvice::class.java)!!.basePackages)
    }

    @Test fun `detaching hands the signed-in member to the service and answers the new world`() {
        val detached = WorkWorldLinkResponse("fork", world)
        `when`(links.detachInheritedWorld("fork", owner.toString())).thenReturn(detached)

        assertSame(detached, works.detachInheritedWorld("fork", principal))
    }

    @Test fun `the detach route is a 201 POST`() {
        val method = WorkWorldController::class.java.methods.first { it.name == "detachInheritedWorld" }
        assertEquals(listOf("/works/{id}/inherited-world/detach"), AnnotatedElementUtils.findMergedAnnotation(method, PostMapping::class.java)!!.value.toList())
        assertEquals(HttpStatus.CREATED, AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus::class.java)!!.code)
    }

    @Test fun `the world studio error handler does not apply to this controller so the existing endpoints answer as before`() {
        val advice = AnnotatedElementUtils.findMergedAnnotation(WorldStudioExceptionHandler::class.java, RestControllerAdvice::class.java)!!
        assertFalse(WorkWorldController::class in advice.assignableTypes)
        assertEquals(0, advice.basePackages.size + advice.basePackageClasses.size + advice.annotations.size)
    }
}