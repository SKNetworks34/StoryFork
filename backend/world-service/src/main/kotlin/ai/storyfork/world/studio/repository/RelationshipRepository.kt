package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.Relationship
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface RelationshipRepository : JpaRepository<Relationship, UUID> {
}
