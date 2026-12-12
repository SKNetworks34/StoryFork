package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.WorldRevisionRelationship
import ai.storyfork.world.studio.entity.RevisionRelationshipKey
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface WorldRevisionRelationshipRepository : JpaRepository<WorldRevisionRelationship, RevisionRelationshipKey> {
    fun findAllByIdRevisionId(revisionId: UUID): List<WorldRevisionRelationship>
}
