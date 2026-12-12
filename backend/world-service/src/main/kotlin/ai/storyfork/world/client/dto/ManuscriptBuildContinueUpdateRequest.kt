package ai.storyfork.world.client.dto

import java.util.UUID

data class ManuscriptBuildContinueUpdateRequest(
    val jobId: UUID,
    val jobVersion: Long,
    val workId: String,
    val worldId: UUID,
    val owner: UUID,
)