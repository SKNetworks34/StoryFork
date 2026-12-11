package ai.storyfork.content.world.client

import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.work.service.dto.WorkWorldLinkResponse
import java.util.UUID
import org.springframework.stereotype.Component

@Component
class LocalWorkLinkClient(private val links: WorkWorldService) : WorkLinkClient {
    override fun link(workId: String, owner: String, worldId: UUID?): WorkWorldLinkResponse =
        links.link(workId, owner, worldId)

    override fun linkedWorldId(workId: String, owner: String): UUID? =
        links.linkedWorldId(workId, owner)

    override fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String> =
        links.linkedWorkIds(worldIds)
}
