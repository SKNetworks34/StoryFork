package ai.storyfork.content.world.service

import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.world.service.dto.WorldCheckpointResponse
import ai.storyfork.content.world.service.dto.WorldCheckpointSummary
import ai.storyfork.content.worldclient.LegacyWorldClient
import org.springframework.stereotype.Service

@Service
class WorldCheckpointService(
    private val access: WorkAccessService,
    private val worlds: WorldService,
    private val legacy: LegacyWorldClient,
) {
    fun create(work: String, owner: String): WorldCheckpointResponse =
        legacy.createCheckpoint(worlds.contextFor(work, owner))

    fun list(work: String, owner: String): List<WorldCheckpointSummary> {
        access.own(work, owner)
        return legacy.listCheckpoints(work)
    }

    fun read(work: String, owner: String, id: String): WorldCheckpointResponse {
        access.own(work, owner)
        return legacy.readCheckpoint(work, id)
    }
}
