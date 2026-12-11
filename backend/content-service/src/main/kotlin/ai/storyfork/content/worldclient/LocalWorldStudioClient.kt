package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildService
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.WorldCoverService
import ai.storyfork.content.world.service.WorldStudioService
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.studio.entity.StudioWorld
import ai.storyfork.content.world.studio.repository.StudioWorldRepository
import java.util.Optional
import java.util.UUID
import org.springframework.stereotype.Component

/** 같은 프로세스의 WorldStudio·표지·원고 구축 서비스에 위임한다. */
@Component
class LocalWorldStudioClient(
    private val studio: WorldStudioService,
    private val studios: StudioWorldRepository,
    private val covers: WorldCoverService,
    private val build: ManuscriptBuildService,
) : WorldStudioClient {
    override fun findById(id: UUID): Optional<StudioWorld> = studios.findById(id)
    override fun worldCounts(): List<Array<Any>> = studios.worldCounts()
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
    override fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse =
        studio.revisionSummary(worldId, subject, revisionId)
    override fun read(worldId: UUID, subject: UUID, size: String?): WorldCoverImage = covers.read(worldId, subject, size)
    override fun matches(id: String, owner: UUID, request: ManuscriptBuildRequest): Boolean = build.matches(id, owner, request)
    override fun status(id: UUID, owner: UUID): ManuscriptBuildResponse? = build.status(id, owner)
    override fun freeze(workId: String, owner: String): ManuscriptBuildInput = build.freeze(workId, owner)
    override fun freezeUpdate(
        workId: String,
        excluded: Set<ManuscriptBuildVersion>,
        only: Set<Int>?,
    ): ManuscriptBuildInput? = build.freezeUpdate(workId, excluded, only)
    override fun failQueued(id: UUID, owner: UUID, code: String) = build.failQueued(id, owner, code)
    override fun prepare(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput) =
        build.prepare(id, workId, owner, request, sources)
    override fun prepareUpdate(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput) =
        build.prepareUpdate(id, workId, owner, request, sources)
}
