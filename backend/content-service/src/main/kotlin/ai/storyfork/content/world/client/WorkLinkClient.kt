package ai.storyfork.content.world.client

import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import java.util.UUID

/** World → Content 작품·세계관 연결. 기본 구현은 현 [ai.storyfork.content.work.service.WorkWorldService] 위임. */
interface WorkLinkClient {
    fun link(workId: String, owner: String, worldId: UUID?): WorkWorldLinkResponse
    fun linkedWorldId(workId: String, owner: String): UUID?
    fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String>
}
