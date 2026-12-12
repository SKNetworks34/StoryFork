package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.WorldEntity
import org.springframework.data.jpa.repository.*

interface WorldRepository : JpaRepository<WorldEntity, String> {

}
