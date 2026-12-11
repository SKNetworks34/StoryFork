package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.WorldCoverService
import ai.storyfork.content.world.service.WorldStudioService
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
import ai.storyfork.content.world.studio.repository.StudioWorldRepository
import java.util.UUID
import org.springframework.stereotype.Component

/** 같은 프로세스의 WorldStudio·표지 서비스에 위임한다. */
@Component
class LocalWorldStudioClient(
    private val studio: WorldStudioService,
    private val studios: StudioWorldRepository,
    private val covers: WorldCoverService,
) : WorldStudioClient {
    override fun ownerSubject(id: UUID): UUID? =
        studios.findById(id).orElse(null)?.takeIf { it.deletedAt == null }?.ownerSubject
    override fun worldCounts(): Map<String, Int> =
        studios.worldCounts().associate { it[0] as String to (it[1] as Number).toInt() }
    override fun list(subject: UUID): List<WorldStudioSummaryResponse> = studio.list(subject)
    override fun create(subject: UUID, request: CreateWorldRequest): WorldDraftResponse = studio.create(subject, request)
    override fun edit(worldId: UUID, subject: UUID, request: EditWorldDraftRequest, summary: Boolean): WorldDraftResponse =
        studio.edit(worldId, subject, request, summary)
    override fun delete(worldId: UUID, subject: UUID, linked: Boolean) = studio.delete(worldId, subject, linked)
    override fun hasCard(worldId: UUID, subject: UUID, cardId: UUID): Boolean = studio.hasCard(worldId, subject, cardId)
    override fun draft(
        worldId: UUID,
        subject: UUID,
        episode: Int?,
        allowIncomplete: Boolean,
        summary: Boolean,
    ): WorldDraftResponse = studio.draft(worldId, subject, episode, allowIncomplete, summary)
    override fun save(worldId: UUID, subject: UUID, request: SaveWorldRequest): WorldRevisionResponse =
        studio.save(worldId, subject, request)
    override fun publication(worldId: UUID, subject: UUID, request: PublicationRequest): PublicationResponse =
        studio.publication(worldId, subject, request)
    override fun revisionSummaries(worldId: UUID, subject: UUID): List<WorldRevisionSummaryResponse> =
        studio.revisionSummaries(worldId, subject)
    override fun revision(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionResponse =
        studio.revision(worldId, subject, revisionId)
    override fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse =
        studio.revisionSummary(worldId, subject, revisionId)
    override fun read(worldId: UUID, subject: UUID, size: String?): WorldCoverImage = covers.read(worldId, subject, size)
}
