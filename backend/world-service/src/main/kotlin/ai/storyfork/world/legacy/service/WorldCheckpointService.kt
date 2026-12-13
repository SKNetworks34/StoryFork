package ai.storyfork.world.legacy.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world._common.helper.contentId
import ai.storyfork.world.legacy.entity.WorldCheckpointEntity
import ai.storyfork.world.legacy.repository.WorldCheckpointRepository
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.SettingPayload
import ai.storyfork.world.legacy.service.dto.WorldCheckpointResponse
import ai.storyfork.world.legacy.service.dto.WorldCheckpointSummary
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

@Service
@Transactional("legacyWorldTransactionManager")
class WorldCheckpointService(
    private val world: WorldService,
    private val checkpoints: WorldCheckpointRepository,
    private val mapper: ObjectMapper,
) {
    fun create(ctx: LegacyWorldContext): WorldCheckpointResponse {
        val saved = world.read(ctx).settings
        val row = checkpoints.save(
            WorldCheckpointEntity(
                id = contentId(),
                workId = ctx.workId,
                createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS),
                snapshot = mapper.writeValueAsString(saved),
            ),
        )
        return WorldCheckpointResponse(row.id, row.createdAt.toString(), saved)
    }

    fun list(workId: String): List<WorldCheckpointSummary> =
        checkpoints.findAllByWorkIdOrderByCreatedAtDescIdDesc(workId)
            .map { WorldCheckpointSummary(it.id, it.createdAt.toString()) }

    fun read(workId: String, id: String): WorldCheckpointResponse {
        val row = checkpoints.findByWorkIdAndId(workId, id)
            ?: throw ContentFailure(404, "세계관 체크포인트를 찾을 수 없어요.")
        return WorldCheckpointResponse(
            row.id, row.createdAt.toString(),
            mapper.readValue(row.snapshot, Array<SettingPayload>::class.java).toList(),
        )
    }
}
