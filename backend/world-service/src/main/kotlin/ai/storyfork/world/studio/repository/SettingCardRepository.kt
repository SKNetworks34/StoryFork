package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.SettingCard
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface SettingCardRepository : JpaRepository<SettingCard, UUID> {
    fun findAllByWorldId(worldId: UUID): List<SettingCard>
    fun countByWorldId(worldId: UUID): Long
}
