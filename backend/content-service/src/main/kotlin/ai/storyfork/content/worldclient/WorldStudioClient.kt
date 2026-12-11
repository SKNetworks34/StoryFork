package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.PublicationRequest
import ai.storyfork.content.world.service.dto.PublicationResponse
import ai.storyfork.content.world.service.dto.SaveWorldRequest
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.service.dto.WorldStudioSummaryResponse
import ai.storyfork.content.world.studio.entity.StudioWorld
import java.util.Optional
import java.util.UUID

/**
 * Content가 WorldStudio·표지에 쓰는 포트다. 지금은 같은 프로세스 위임이고, 이후 world-service HTTP로 바뀐다.
 * 원고 구축은 [ManuscriptBuildClient]다(WorkWorldService 생성자 순환 방지).
 */
interface WorldStudioClient {
    fun findById(id: UUID): Optional<StudioWorld>
    fun worldCounts(): List<Array<Any>>
    fun list(subject: UUID): List<WorldStudioSummaryResponse>
    fun create(subject: UUID, request: CreateWorldRequest): WorldDraftResponse
    fun edit(worldId: UUID, subject: UUID, request: EditWorldDraftRequest, summary: Boolean = false): WorldDraftResponse
    fun delete(worldId: UUID, subject: UUID, linked: Boolean)
    fun hasCard(worldId: UUID, subject: UUID, cardId: UUID): Boolean
    fun draft(
        worldId: UUID,
        subject: UUID,
        episode: Int? = null,
        allowIncomplete: Boolean = false,
        summary: Boolean = false,
    ): WorldDraftResponse
    fun save(worldId: UUID, subject: UUID, request: SaveWorldRequest): WorldRevisionResponse
    fun publication(worldId: UUID, subject: UUID, request: PublicationRequest): PublicationResponse
    fun revisionSummaries(worldId: UUID, subject: UUID): List<WorldRevisionSummaryResponse>
    fun revision(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionResponse
    fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse
    fun read(worldId: UUID, subject: UUID, size: String? = null): WorldCoverImage
}
