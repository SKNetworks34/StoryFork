package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.WorldSaveRequest
import ai.storyfork.world.studio.entity.WorldSaveKey
import org.springframework.data.jpa.repository.JpaRepository

interface WorldSaveRequestRepository : JpaRepository<WorldSaveRequest, WorldSaveKey> {
    fun findAllByIdWorldId(worldId: java.util.UUID): List<WorldSaveRequest>
}
