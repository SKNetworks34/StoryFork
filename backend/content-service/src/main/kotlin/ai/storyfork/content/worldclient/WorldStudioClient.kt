package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.CreateWorldRequest
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import ai.storyfork.content.world.service.dto.WorldCoverImage
import ai.storyfork.content.world.service.dto.WorldDraftResponse
import ai.storyfork.content.world.service.dto.WorldRevisionSummaryResponse
import ai.storyfork.content.world.studio.entity.StudioWorld
import java.util.Optional
import java.util.UUID

/**
 * Content가 WorldStudio·표지·원고 구축에 쓰는 포트다. 지금은 같은 프로세스 위임이고, 이후 world-service HTTP로 바뀐다.
 * 호출부가 실제로 쓰는 메서드만 둔다(계약 §9.1 Content→World).
 */
interface WorldStudioClient {
    fun findById(id: UUID): Optional<StudioWorld>
    fun worldCounts(): List<Array<Any>>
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
    fun revisionSummary(worldId: UUID, subject: UUID, revisionId: UUID): WorldRevisionSummaryResponse
    fun read(worldId: UUID, subject: UUID, size: String? = null): WorldCoverImage
    fun matches(id: String, owner: UUID, request: ManuscriptBuildRequest): Boolean
    fun status(id: UUID, owner: UUID): ManuscriptBuildResponse?
    fun freeze(workId: String, owner: String): ManuscriptBuildInput
    fun freezeUpdate(
        workId: String,
        excluded: Set<ManuscriptBuildVersion>,
        only: Set<Int>? = null,
    ): ManuscriptBuildInput?
    fun failQueued(id: UUID, owner: UUID, code: String)
    fun prepare(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)
    fun prepareUpdate(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)
}
