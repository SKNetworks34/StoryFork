package ai.storyfork.world

import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.controller.WorldStudioController
import ai.storyfork.world.domain.RepublishedMemoryReview
import ai.storyfork.world.domain.memoryReviews
import ai.storyfork.world.domain.withMemoryReviews
import ai.storyfork.world.service.ManuscriptBuildSnapshot
import ai.storyfork.world.service.WorldCardImageService
import ai.storyfork.world.service.WorldCoverService
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.service.dto.CardPayload
import ai.storyfork.world.service.dto.CreateWorldRequest
import ai.storyfork.world.service.dto.EditWorldDraftRequest
import ai.storyfork.world.service.dto.WorldDraftResponse
import ai.storyfork.world.service.dto.WorldStudioSummaryResponse
import java.security.Principal
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`

/** 소유자 WorldStudio 컨트롤러의 linkedWorkId·기억 후보 필터·회차 검증. 서비스는 대역이다. */
class WorldStudioControllerTest {
    private val studio = mock(WorldStudioService::class.java)
    private val links = mock(WorkLinkClient::class.java)
    private val manuscripts = mock(ManuscriptBuildSnapshot::class.java)
    private val studios = WorldStudioController(
        studio, mock(WorldCoverService::class.java), links,
        mock(WorldCardImageService::class.java), manuscripts,
    )
    private val owner = UUID.randomUUID()
    private val principal = Principal { owner.toString() }
    private val world = UUID.randomUUID()

    private fun draft(id: UUID = world, revision: Long = 1) =
        WorldDraftResponse(id, revision, null, null, "세계관", "", emptyList(), emptyList())

    @Test fun `the owner's world list tells which work each world is linked to with one lookup`() {
        val unlinked = UUID.randomUUID()
        `when`(studio.list(owner)).thenReturn(listOf(
            WorldStudioSummaryResponse(world, "연결한 세계관", "", 2, "current"),
            WorldStudioSummaryResponse(unlinked, "연결 없는 세계관", "", 0, "current"),
        ))
        `when`(links.linkedWorkIds(listOf(world, unlinked))).thenReturn(mapOf(world to "work"))

        val listed = studios.list(principal)

        assertEquals(listOf("work", null), listed.map { it.linkedWorkId })
        assertEquals(listOf("연결한 세계관", "연결 없는 세계관"), listed.map { it.name })
        verify(links, times(1)).linkedWorkIds(listOf(world, unlinked))
    }

    @Test fun `every draft response of the owner carries the linked work, also right after a save`() {
        val create = CreateWorldRequest("세계관", "", world)
        val edit = EditWorldDraftRequest(1, "세계관", "", key = "save")
        `when`(studio.create(owner, create)).thenReturn(draft(revision = 0))
        `when`(studio.draft(world, owner, null, true)).thenReturn(draft())
        `when`(studio.edit(world, owner, edit)).thenReturn(draft(revision = 2))
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(mapOf(world to "work"))

        assertEquals(draft(revision = 0).copy(linkedWorkId = "work"), studios.create(principal, create))
        assertEquals(draft().copy(linkedWorkId = "work"), studios.read(world, principal))
        assertEquals(draft(revision = 2).copy(linkedWorkId = "work"), studios.edit(world, principal, edit))

        val other = UUID.randomUUID()
        `when`(studio.draft(other, owner, null, true)).thenReturn(draft(other))
        assertNull(studios.read(other, principal).linkedWorkId)
    }

    @Test fun `owner draft only exposes unsettled memory candidates from the linked work's current published versions`() {
        val current = RepublishedMemoryReview("v2", "새 기억")
        val card = CardPayload(UUID.randomUUID(), "길동", "본문", "character", "basic").withMemoryReviews(mapOf(
            2 to current,
            3 to RepublishedMemoryReview("old-v3", "이전 발행본"),
            4 to RepublishedMemoryReview("v4", "", settled = true),
        ))
        `when`(studio.draft(world, owner, null, true)).thenReturn(draft().copy(cards = listOf(card)))
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(mapOf(world to "work"))
        `when`(manuscripts.publishedVersionIds("work")).thenReturn(mapOf(2 to "v2", 3 to "new-v3", 4 to "v4"))

        assertEquals(mapOf(2 to current), studios.read(world, principal).cards.single().memoryReviews())
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(emptyMap())
        assertTrue(studios.read(world, principal).cards.single().memoryReviews().isEmpty())
    }

    @Test fun `the owner reads a draft as of an episode and a malformed episode is an input error that never reaches the service`() {
        `when`(studio.draft(world, owner, 3, true)).thenReturn(draft())
        `when`(links.linkedWorkIds(listOf(world))).thenReturn(mapOf(world to "work"))

        assertEquals(draft().copy(linkedWorkId = "work"), studios.read(world, principal, "3"))
        verify(studio).draft(world, owner, 3, true)
        for (bad in listOf("0", "-2", "abc", "1.5", "")) {
            assertThrows(IllegalArgumentException::class.java, { studios.read(world, principal, bad) }, bad)
        }
        verifyNoMoreInteractions(studio)
    }
}
