package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID

/**
 * Content 전처리가 원고 구축에 쓰는 포트다. WorldStudioClient와 분리해
 * WorkWorldService ↔ ManuscriptBuildService 생성자 순환을 막는다.
 */
interface ManuscriptBuildClient {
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
