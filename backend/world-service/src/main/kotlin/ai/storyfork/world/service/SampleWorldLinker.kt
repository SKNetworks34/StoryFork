package ai.storyfork.world.service

import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.studio.entity.SampleSeedCompletion
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.entity.WorldDraft
import ai.storyfork.world.studio.entity.WorldRelationshipState
import ai.storyfork.world.studio.entity.WorldSaveKey
import ai.storyfork.world.studio.entity.WorldSaveRequest
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import java.util.UUID
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * 샘플 작품·시더 결과를 잠그고 연결한다.
 * 옛 설정집 revision은 Content world-port `legacySettingRevision`으로 확인한다.
 */
@Service
@ConditionalOnProperty(name = ["app.worldstudio.sample-world-link-enabled"], havingValue = "true")
class SampleWorldLinker(
    private val access: WorkAccessClient,
    @Qualifier("worldStudioEntityManager") private val em: EntityManager,
    @Qualifier("worldStudioTransactions") private val transaction: TransactionTemplate,
    private val mapper: JsonMapper,
) {

    internal fun link(sample: SampleWorld, inputHash: String, revision: UUID): Boolean = checkNotNull(transaction.execute {
        val work = access.own(sample.workId, sample.ownerId)
        if (access.worldStudioId(sample.workId) != null || work.ownerId != sample.ownerId || !work.publiclyVisible() ||
            work.revision != 0 || work.worldId != sample.workId ||
            access.legacySettingRevision(sample.workId, sample.ownerId) != 0
        ) {
            return@execute false
        }
        val world = em.find(StudioWorld::class.java, sample.worldId, LockModeType.PESSIMISTIC_WRITE) ?: return@execute false
        if (em.find(SampleSeedCompletion::class.java, sample.worldId) != null) return@execute false
        val draft = em.find(WorldDraft::class.java, sample.worldId) ?: return@execute false
        val state = em.find(WorldRelationshipState::class.java, sample.worldId) ?: return@execute false
        val receipt = em.find(WorldSaveRequest::class.java, WorldSaveKey(sample.worldId, sampleSaveRequest(sample).key))
        val position = samplePosition(sample, inputHash, world, draft, state, receipt, mapper)
        if (position?.savedRevision != revision) return@execute false
        em.persist(SampleSeedCompletion(sample.worldId))
        access.recordSampleWorldLink(sample.workId, sample.worldId)
        true
    })

    internal fun rememberManualChoice(id: UUID) {
        transaction.execute {
            val state = em.find(WorldRelationshipState::class.java, id) ?: return@execute
            if (!state.creationHash.startsWith("sample-seed-v1:")) return@execute
            em.find(StudioWorld::class.java, id, LockModeType.PESSIMISTIC_WRITE) ?: return@execute
            if (em.find(SampleSeedCompletion::class.java, id) == null) em.persist(SampleSeedCompletion(id))
        }
    }
}
