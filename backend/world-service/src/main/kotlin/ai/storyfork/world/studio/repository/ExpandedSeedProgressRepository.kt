package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.ExpandedSeedProgress
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface ExpandedSeedProgressRepository:JpaRepository<ExpandedSeedProgress,UUID> {
    fun findAllByCompletedFalse():List<ExpandedSeedProgress>
}
