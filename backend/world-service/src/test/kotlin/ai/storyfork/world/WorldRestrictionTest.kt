package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.EventSaveFailure
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse
import ai.storyfork.world.controller.InternalWorldStudioController
import ai.storyfork.world.service.InternalWorldStudioService
import ai.storyfork.world.service.dto.OperationsWorldResponse
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.entity.WorldDraft
import ai.storyfork.world.studio.entity.WorldRevision
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldDraftRepository
import ai.storyfork.world.studio.repository.WorldRevisionRepository
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod

/**
 * 운영자의 공개 세계관 제한(DEC-45)을 DB 없이 검증한다. 공개 경로 404는 PublicWorldServiceTest가, 실제 쿼리·마이그레이션은 CI 통합 테스트가 확인한다.
 */
class WorldRestrictionTest {
    private val worlds = mock(StudioWorldRepository::class.java)
    private val revisions = mock(WorldRevisionRepository::class.java)
    private val drafts = mock(WorldDraftRepository::class.java)
    private val links = mock(WorkLinkClient::class.java)
    private val outbox = mock(EventClient::class.java)
    private val studioManager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val service = InternalWorldStudioService(worlds, revisions, drafts, links, outbox, studioManager)
    private val t0 = Instant.parse("2026-11-01T00:00:00Z")

    private fun world(visibility: String = "public", genre: String? = "genre-01", saved: UUID? = null, at: Instant = t0, restricted: Boolean = false) =
        StudioWorld(UUID.randomUUID(), UUID.randomUUID(), saved, createdAt = at, visibility = visibility, genre = genre, restricted = restricted)

    private fun live(row: StudioWorld, draft: String = "세계", saved: String? = null) {
        `when`(worlds.lockLive(row.id)).thenReturn(row)
        `when`(worlds.saveAndFlush(row)).thenReturn(row)
        val revisionId = row.currentRevisionId
        if (revisionId != null) {
            `when`(revisions.findById(revisionId)).thenReturn(Optional.of(WorldRevision(revisionId, row.id, 1, saved ?: draft, "설명", sealed = true)))
        } else {
            `when`(drafts.findById(row.id)).thenReturn(Optional.of(WorldDraft(row.id, draft)))
        }
        `when`(links.linkedWorkIds(listOf(row.id))).thenReturn(emptyMap())
        `when`(outbox.save(any(ContentEventRequest::class.java) ?: ContentEventRequest(null, "", "", "", ""))).thenAnswer {
            ContentEventResponse(UUID.randomUUID(), true)
        }
    }

    private fun failure(block: () -> Unit) = assertThrows(ContentFailure::class.java, block)

    @Test fun `the operator list shows every live world newest first with the saved name, else the draft name, and the linked work`() {
        val revisionId = UUID.randomUUID()
        val saved = world(saved = revisionId, at = t0.plusSeconds(60), restricted = true)
        val draftOnly = world(visibility = "private", genre = null)
        `when`(worlds.listForOperations()).thenReturn(listOf(saved, draftOnly))
        `when`(revisions.findAllById(listOf(revisionId))).thenReturn(listOf(WorldRevision(revisionId, saved.id, 2, "저장된 이름", "설명", sealed = true)))
        `when`(drafts.findAllById(listOf(saved.id, draftOnly.id))).thenReturn(listOf(WorldDraft(saved.id, "초안 이름 A"), WorldDraft(draftOnly.id, "초안 이름 B")))
        `when`(links.linkedWorkIds(listOf(saved.id, draftOnly.id))).thenReturn(mapOf(saved.id to "work-1"))

        assertEquals(listOf(
            OperationsWorldResponse(saved.id, saved.ownerSubject, "저장된 이름", "public", true, true, "genre-01", "work-1", t0.plusSeconds(60)),
            OperationsWorldResponse(draftOnly.id, draftOnly.ownerSubject, "초안 이름 B", "private", false, false, null, null, t0),
        ), service.list())
        verify(links, times(1)).linkedWorkIds(listOf(saved.id, draftOnly.id))
        verifyNoInteractions(outbox)
    }

    @Test fun `restrict and unrestrict flip the flag on the locked live world and answer with the list element`() {
        val row = world()
        live(row)
        `when`(links.linkedWorkIds(listOf(row.id))).thenReturn(mapOf(row.id to "work-1"))

        assertEquals(OperationsWorldResponse(row.id, row.ownerSubject, "세계", "public", false, true, "genre-01", "work-1", t0), service.restrict(row.id, true))
        assertTrue(row.restricted)
        assertTrue(service.restrict(row.id, true).restricted)
        assertFalse(service.restrict(row.id, false).restricted)
        assertFalse(row.restricted)
        verify(worlds, atLeast(3)).lockLive(row.id)
    }

    @Test fun `a missing or deleted world is 404 because the live lookup skips deleted worlds`() {
        val id = UUID.randomUUID()
        `when`(worlds.lockLive(id)).thenReturn(null)
        val deleted = world().also { it.deletedAt = t0 }
        `when`(worlds.lockLive(deleted.id)).thenReturn(null)

        assertEquals(404, failure { service.restrict(id, true) }.status)
        assertEquals(404, failure { service.restrict(deleted.id, true) }.status)
        verifyNoInteractions(links, outbox)
    }

    private fun saved() = mockingDetails(outbox).invocations.filter { it.method.name == "save" }.map { it.arguments[0] as ContentEventRequest }

    @Test fun `restrict and unrestrict record world-restricted and world-unrestricted events`() {
        val revisionId = UUID.randomUUID()
        val row = world(saved = revisionId)
        live(row, draft = "초안 이름", saved = "용의 땅")

        service.restrict(row.id, false)
        service.restrict(row.id, true)
        service.restrict(row.id, true)
        service.restrict(row.id, false)

        val events = saved()
        assertEquals(listOf("content.operator.world-restricted", "content.operator.world-unrestricted"), events.map { it.type })
        assertEquals(listOf(row.ownerSubject.toString(), row.ownerSubject.toString()), events.map { it.recipientMemberId })
        assertEquals(listOf("world" to row.id.toString(), "world" to row.id.toString()), events.map { it.resourceType to it.resourceId })
        assertEquals(listOf("용의 땅", "용의 땅"), events.map { it.detailTitle })
        assertTrue(events[0].idempotencyKey!!.matches(Regex("world-restriction:${row.id}:restricted:\\d+")))
        assertTrue(events[1].idempotencyKey!!.matches(Regex("world-restriction:${row.id}:unrestricted:\\d+")))
    }

    @Test fun `an unchanged flag does not write an outbox event`() {
        val row = world(restricted = true)
        live(row, draft = "용의 땅")
        row.restrictionNotifyKey = null

        assertTrue(service.restrict(row.id, true).restricted)

        verify(outbox, never()).save(any(ContentEventRequest::class.java) ?: ContentEventRequest(null, "", "", "", ""))
    }

    @Test fun `a failed outbox save throws and is not swallowed`() {
        val row = world()
        live(row, draft = "용의 땅")
        `when`(outbox.save(any(ContentEventRequest::class.java) ?: ContentEventRequest(null, "", "", "", "")))
            .thenThrow(EventSaveFailure(false, 503))

        val failure = assertThrows(ContentFailure::class.java) { service.restrict(row.id, true) }
        assertEquals(502, failure.status)
        assertTrue(row.restricted)
    }

    @Test fun `a blank name is stored as a null detail title`() {
        val row = world()
        live(row, draft = "  ")

        service.restrict(row.id, true)

        assertNull(saved().single().detailTitle)
    }

    @Test fun `the event is recorded inside the content transaction before the linked-work lookup`() {
        val row = world()
        live(row, draft = "용의 땅")
        `when`(links.linkedWorkIds(listOf(row.id))).thenThrow(IllegalStateException("content db down"))

        assertThrows(IllegalStateException::class.java) { service.restrict(row.id, true) }

        assertTrue(row.restricted)
        assertEquals(listOf("content.operator.world-restricted"), saved().map { it.type })
        inOrder(outbox, links).apply {
            verify(outbox).save(any(ContentEventRequest::class.java) ?: ContentEventRequest(null, "", "", "", ""))
            verify(links).linkedWorkIds(listOf(row.id))
        }
    }

    @Test fun `the public list queries leave out restricted worlds and the live lookup leaves out deleted ones`() {
        for (name in listOf("listed", "listedByGenre")) {
            val query = StudioWorldRepository::class.java.methods.single { it.name == name }.getAnnotation(Query::class.java).value
            assertTrue(query.contains("w.restricted = false"), name)
        }
        for (name in listOf("lockLive", "listForOperations")) {
            val query = StudioWorldRepository::class.java.methods.single { it.name == name }.getAnnotation(Query::class.java).value
            assertTrue(query.contains("w.deletedAt is null"), name)
        }
    }

    private fun route(type: Class<*>, name: String): Pair<String, List<RequestMethod>> {
        val method = type.methods.single { it.name == name }
        val base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping::class.java)!!.path.singleOrNull().orEmpty()
        val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)!!
        return (base + mapping.path.singleOrNull().orEmpty()) to mapping.method.toList()
    }

    @Test fun `the internal API keeps the contract paths and methods`() {
        val internal = InternalWorldStudioController::class.java
        assertEquals("/internal/v1/world-studios" to listOf(RequestMethod.GET), route(internal, "list"))
        assertEquals("/internal/v1/world-studios/{worldId}/restriction" to listOf(RequestMethod.PUT), route(internal, "restrict"))
        assertEquals("/internal/v1/world-studios/{worldId}/restriction" to listOf(RequestMethod.DELETE), route(internal, "unrestrict"))
    }

    @Test fun `V17 adds the flag and the entity maps it`() {
        val v17 = Files.readString(Path.of("src/main/resources/db/migration/worldstudio/V17__world_restriction.sql"))
        assertTrue(v17.contains("ALTER TABLE worldstudio.world ADD COLUMN restricted boolean NOT NULL DEFAULT false;"))
        assertTrue(StudioWorld::class.java.declaredFields.any { it.name == "restricted" })
    }
}
