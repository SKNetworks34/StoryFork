package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildService
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID
import org.springframework.stereotype.Component

/** 같은 프로세스의 ManuscriptBuildService에 위임한다. */
@Component
class LocalManuscriptBuildClient(private val build: ManuscriptBuildService) : ManuscriptBuildClient {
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
