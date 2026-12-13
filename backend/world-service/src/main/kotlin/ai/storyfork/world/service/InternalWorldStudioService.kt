package ai.storyfork.world.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.EventSaveFailure
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.service.dto.OperationsWorldResponse
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldDraftRepository
import ai.storyfork.world.studio.repository.WorldRevisionRepository
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

private const val WORLD_RESTRICTED = "content.operator.world-restricted"
private const val WORLD_UNRESTRICTED = "content.operator.world-unrestricted"
private const val EVENT_ATTEMPTS = 3

/**
 * 운영 전용 세계관 조회·제한.
 * D7: 제한을 WorldStudio 트랜잭션에 커밋한 뒤 Content events를 같은 idempotencyKey로 최대 3회 호출한다.
 * 확정 4xx면 당시 changeId가 아직 유효할 때만 제한을 되돌리고, 재시도 실패면 제한·notify_key는 유지하고 502다.
 */
@Service
class InternalWorldStudioService(
    private val worlds: StudioWorldRepository,
    private val revisions: WorldRevisionRepository,
    private val drafts: WorldDraftRepository,
    private val links: WorkLinkClient,
    private val outbox: EventClient,
    @Qualifier("worldStudioTransactionManager") studioManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val transaction = TransactionTemplate(studioManager)

    fun list(): List<OperationsWorldResponse> = withLinks(transaction.execute { views(worlds.listForOperations()) }!!)

    fun restrict(worldId: UUID, restricted: Boolean): OperationsWorldResponse {
        val prepared = transaction.execute {
            val world = worlds.lockLive(worldId) ?: throw ContentFailure(404, "세계관을 찾을 수 없어요.")
            val previous = world.restricted
            val changed = previous != restricted
            val name = world.currentRevisionId?.let { revisions.findById(it).orElse(null) }?.name
                ?: drafts.findById(world.id).orElse(null)?.name.orEmpty()
            if (changed) {
                val priorChangeId = world.restrictionChangeId
                val priorChangedAt = world.restrictionChangedAt
                val priorNotifyKey = world.restrictionNotifyKey
                val changedAt = Instant.now()
                val changeId = UUID.randomUUID()
                val notifyKey = restrictionNotifyKey(worldId, restricted, changedAt)
                world.restricted = restricted
                world.restrictionChangeId = changeId
                world.restrictionChangedAt = changedAt
                world.restrictionNotifyKey = notifyKey
                worlds.saveAndFlush(world)
                RestrictStep(world, name, changed, previous, changeId, notifyKey, priorChangeId, priorChangedAt, priorNotifyKey)
            } else {
                RestrictStep(world, name, changed, previous, null, world.restrictionNotifyKey, null, null, null)
            }
        }!!
        prepared.notifyKey?.let { key ->
            val request = contentEventRequest(worldId, restricted, key, prepared)
            if (prepared.changed) {
                saveEventOrRevert(
                    worldId, prepared.previous, request, prepared.changeId!!,
                    prepared.previousChangeId, prepared.previousChangedAt, prepared.previousNotifyKey,
                )
            } else {
                saveEventOrRevert(worldId, prepared.previous, request, changeId = null)
            }
        }
        val view = OperationsWorldResponse(
            prepared.world.id, prepared.world.ownerSubject, prepared.name, prepared.world.visibility,
            prepared.world.currentRevisionId != null, restricted, prepared.world.genre, null, prepared.world.createdAt,
        )
        // 제한 본문은 이미 커밋됐다. 연결 작품 조회 실패를 502로 덮지 않는다.
        return try {
            withLinks(listOf(view)).single()
        } catch (e: ContentFailure) {
            log.warn("restrict linked-work lookup failed for worldId={}", worldId, e)
            view
        }
    }

    /**
     * 단위 테스트용: 같은 키로 최대 [EVENT_ATTEMPTS]회.
     * [changeId]가 있으면 확정 4xx 시 해당 changeId가 아직 world에 있을 때만 되돌리고, 직전 메타데이터를 복원한다.
     * 변경 없는 재전송(changeId=null)은 되돌릴 것이 없어 유지 문구를 쓴다.
     */
    internal fun saveEventOrRevert(
        worldId: UUID,
        previous: Boolean,
        request: ContentEventRequest,
        changeId: UUID? = null,
        previousChangeId: UUID? = null,
        previousChangedAt: Instant? = null,
        previousNotifyKey: String? = null,
    ) {
        repeat(EVENT_ATTEMPTS) { attempt ->
            try {
                outbox.save(request)
                request.idempotencyKey?.let { clearNotifyKey(worldId, it, changeId) }
                return
            } catch (e: EventSaveFailure) {
                if (e.definitive) {
                    if (changeId != null) {
                        val reverted = revertRestrictionIfCurrent(
                            worldId, changeId, previous, previousChangeId, previousChangedAt, previousNotifyKey,
                        )
                        throw ContentFailure(
                            e.status ?: 400,
                            if (reverted) "알림 저장이 거절되어 제한 변경을 취소했습니다."
                            else "알림 저장이 거절되어 제한은 유지됐습니다.",
                        )
                    }
                    throw ContentFailure(e.status ?: 400, "알림 저장이 거절되어 제한은 유지됐습니다.")
                }
                if (attempt == EVENT_ATTEMPTS - 1) {
                    throw ContentFailure(502, "알림 저장에 실패했습니다. 제한은 유지됐으니 다시 시도해 주세요.")
                }
            }
        }
    }

    private fun revertRestrictionIfCurrent(
        worldId: UUID,
        changeId: UUID,
        previous: Boolean,
        previousChangeId: UUID?,
        previousChangedAt: Instant?,
        previousNotifyKey: String?,
    ): Boolean {
        var reverted = false
        transaction.execute {
            val world = worlds.lockLive(worldId) ?: return@execute
            if (world.restrictionChangeId != changeId) return@execute
            world.restricted = previous
            world.restrictionChangeId = previousChangeId
            world.restrictionChangedAt = previousChangedAt
            world.restrictionNotifyKey = previousNotifyKey
            worlds.saveAndFlush(world)
            reverted = true
        }
        return reverted
    }

    private fun clearNotifyKey(worldId: UUID, notifyKey: String, changeId: UUID?) {
        transaction.execute {
            val world = worlds.lockLive(worldId) ?: return@execute
            if (changeId != null && world.restrictionChangeId != changeId) return@execute
            if (world.restrictionNotifyKey != notifyKey) return@execute
            world.restrictionNotifyKey = null
            worlds.saveAndFlush(world)
        }
    }

    private fun contentEventRequest(
        worldId: UUID,
        restricted: Boolean,
        notifyKey: String,
        step: RestrictStep,
    ) = ContentEventRequest(
        idempotencyKey = notifyKey,
        type = if (restricted) WORLD_RESTRICTED else WORLD_UNRESTRICTED,
        recipientMemberId = step.world.ownerSubject.toString(),
        resourceType = "world",
        resourceId = worldId.toString(),
        detailTitle = step.name.ifBlank { null },
    )

    private fun restrictionNotifyKey(worldId: UUID, restricted: Boolean, changedAt: Instant) =
        "world-restriction:$worldId:${if (restricted) "restricted" else "unrestricted"}:${changedAt.toEpochMilli()}"

    private fun views(rows: List<StudioWorld>): List<OperationsWorldResponse> {
        val saved = revisions.findAllById(rows.mapNotNull { it.currentRevisionId }).associate { it.id to it.name }
        val draft = drafts.findAllById(rows.map { it.id }).associate { it.worldId to it.name }
        return rows.map {
            OperationsWorldResponse(
                it.id, it.ownerSubject, saved[it.currentRevisionId] ?: draft[it.id].orEmpty(), it.visibility,
                it.currentRevisionId != null, it.restricted, it.genre, null, it.createdAt,
            )
        }
    }

    private fun withLinks(rows: List<OperationsWorldResponse>): List<OperationsWorldResponse> {
        val linked = links.linkedWorkIds(rows.map { it.worldId })
        return rows.map { it.copy(linkedWorkId = linked[it.worldId]) }
    }

    private data class RestrictStep(
        val world: StudioWorld,
        val name: String,
        val changed: Boolean,
        val previous: Boolean,
        val changeId: UUID?,
        val notifyKey: String?,
        val previousChangeId: UUID?,
        val previousChangedAt: Instant?,
        val previousNotifyKey: String?,
    )
}