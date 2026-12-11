package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.WorldReviewResult
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface WorldReviewResultRepository : JpaRepository<WorldReviewResult, UUID>
