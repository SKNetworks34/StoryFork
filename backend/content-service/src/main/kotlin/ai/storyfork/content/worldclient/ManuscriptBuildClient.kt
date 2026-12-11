package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.util.UUID

/**
 * Content 전처리가 원고 구축에 쓰는 포트다. WorldStudioClient와 분리해
 * WorkWorldService ↔ ManuscriptBuildService 생성자 순환을 막는다.
 * 회차·발행 원고 고정(freeze)은 Content가 읽고 [sources]로만 넘긴다.
 */
interface ManuscriptBuildClient {
    fun matches(id: String, owner: UUID, request: ManuscriptBuildRequest): Boolean
    fun status(id: UUID, owner: UUID): ManuscriptBuildResponse?
    /** 원고 구축 기능이 꺼져 있으면 503. */
    fun requireEnabled()
    fun failQueued(id: UUID, owner: UUID, code: String)
    fun prepare(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)
    fun prepareUpdate(id: UUID, workId: String, owner: UUID, request: ManuscriptBuildRequest, sources: ManuscriptBuildInput)
}
