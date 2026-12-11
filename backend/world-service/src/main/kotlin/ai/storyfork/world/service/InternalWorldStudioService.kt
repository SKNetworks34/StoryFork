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
 * 확정 4xx면 제한을 되돌리고, 재시도 실패면 제한은 유지하고 502다.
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
    private val transaction = TransactionTemplate(studioManager)

    fun list(): List<OperationsWorldResponse> = withLinks(transaction.execute { views(worlds.listForOperations()) }!!)

    fun restrict(worldId: UUID, restricted: Boolean): OperationsWorldResponse {
        val prepared = transaction.execute {
            val world = worlds.lockLive(worldId) ?: throw ContentFailure(404, "세계관을 찾을 수 없어요.")
            val previous = world.restricted
            val changed = previous != restricted
            world.restricted = restricted
            worlds.saveAndFlush(world)
            val name = world.currentRevisionId?.let { revisions.findById(it).orElse(null) }?.name
                ?: drafts.findById(world.id).orElse(null)?.name.orEmpty()
            RestrictStep(world, name, changed, previous)
        }!!
        if (prepared.changed) {
            val key = "world-restriction:$worldId:${if (restricted) "restricted" else "unrestricted"}:${Instant.now().toEpochMilli()}"
            val request = ContentEventRequest(
                idempotencyKey = key,
                type = if (restricted) WORLD_RESTRICTED else WORLD_UNRESTRICTED,
                recipientMemberId = prepared.world.ownerSubject.toString(),
                resourceType = "world",
                resourceId = worldId.toString(),
                detailTitle = prepared.name.ifBlank { null },
            )
            saveEventOrRevert(worldId, prepared.previous, request)
        }
        val view = OperationsWorldResponse(
            prepared.world.id, prepared.world.ownerSubject, prepared.name, prepared.world.visibility,
            prepared.world.currentRevisionId != null, restricted, prepared.world.genre, null, prepared.world.createdAt,
        )
        return withLinks(listOf(view)).single()
    }

    /** 단위 테스트용: 같은 키로 최대 [EVENT_ATTEMPTS]회. */
    internal fun saveEventOrRevert(worldId: UUID, previous: Boolean, request: ContentEventRequest) {
        repeat(EVENT_ATTEMPTS) { attempt ->
            try {
                outbox.save(request)
                return
            } catch (e: EventSaveFailure) {
                if (e.definitive) {
                    revertRestriction(worldId, previous)
                    throw ContentFailure(e.status ?: 400, "알림 저장이 거절되어 제한 변경을 취소했습니다.")
                }
                if (attempt == EVENT_ATTEMPTS - 1) {
                    throw ContentFailure(502, "알림 저장에 실패했습니다. 제한은 유지됐으니 다시 시도해 주세요.")
                }
            }
        }
    }

    private fun revertRestriction(worldId: UUID, previous: Boolean) {
        transaction.execute {
            val world = worlds.lockLive(worldId) ?: return@execute
            world.restricted = previous
            worlds.saveAndFlush(world)
        }
    }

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

    private data class RestrictStep(val world: StudioWorld, val name: String, val changed: Boolean, val previous: Boolean)
}
