package ai.storyfork.world.client

import ai.storyfork.world.client.dto.WorkWorldLinkResponse
import java.util.UUID

/** World → Content 작품·세계관 연결. */
interface WorkLinkClient {
    fun link(workId: String, owner: String, worldId: UUID?): WorkWorldLinkResponse
    fun linkedWorldId(workId: String, owner: String): UUID?
    fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String>
}
