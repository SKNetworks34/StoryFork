package ai.storyfork.content.world.service

import ai.storyfork.content.world.service.dto.CardPayload
import ai.storyfork.content.world.service.dto.EditWorldDraftRequest
import ai.storyfork.content.world.service.dto.RelationshipPayload
import ai.storyfork.content.world.service.dto.SaveWorldRequest
import java.security.MessageDigest
import java.util.UUID
import tools.jackson.databind.json.JsonMapper

internal data class SampleWorld(
    val slug: String,
    val workId: String,
    val ownerId: String,
    val worldId: UUID,
    val name: String,
    val description: String,
    val steps: List<SampleWorldStep>,
)

internal data class SampleWorldStep(
    val episode: Int?,
    val cards: List<CardPayload>,
    val relationships: List<RelationshipPayload>,
    val relationshipEpisodes: Map<UUID, Int> = emptyMap(),
)

internal data class SampleSeedPosition(val nextStep: Int, val savedRevision: UUID?, val pending: Boolean = false, val claimed: Boolean = false)

internal data class SampleSeedWorldRow(
    val id: UUID,
    val ownerSubject: UUID,
    val deletedAt: java.time.Instant? = null,
    var restricted: Boolean = false,
    var visibility: String = "private",
    var genre: String? = null,
    var ownerMetadataVersion: Long = 0,
    var coverObjectKey: String? = null,
    var currentRevisionId: UUID? = null,
)

internal data class SampleSeedDraftRow(
    val worldId: UUID,
    var name: String,
    var description: String,
    var draftRevision: Long = 0,
    var baseWorldRevisionId: UUID? = null,
)

internal data class SampleSeedStateRow(
    val worldId: UUID,
    var graphVersion: Long,
    var creationHash: String,
    var requestKey: String,
    var requestHash: String,
    var expectedDraftRevision: Long,
    var completed: Boolean,
)

internal data class SampleSeedSaveRow(val worldId: UUID, val requestKey: String, val requestHash: String, val revisionId: UUID)

internal fun sampleCreationHash(inputHash: String) = "sample-seed-v1:$inputHash"
internal fun sampleCreateKey(id: UUID) = "sample-world-$id-create"

internal fun sampleEditRequest(world: SampleWorld, index: Int): EditWorldDraftRequest {
    val step = world.steps[index]
    return EditWorldDraftRequest(index.toLong(), world.name, world.description, step.cards, step.relationships,
        "sample-world-${world.worldId}-$index", episode = step.episode, relationshipEpisodes = step.relationshipEpisodes)
}

internal fun sampleSaveRequest(world: SampleWorld) = SaveWorldRequest(world.steps.size.toLong(), "sample-world-${world.worldId}")

internal fun sampleRequestHash(operation: String, id: UUID, value: Any, mapper: JsonMapper) =
    MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(listOf(operation, id, value))).joinToString("") { "%02x".format(it) }

/** 같은 입력의 시더가 남긴 생성·마지막 편집·확정 영수증만 복구한다. */
internal fun samplePosition(
    sample: SampleWorld,
    inputHash: String,
    world: SampleSeedWorldRow,
    draft: SampleSeedDraftRow,
    state: SampleSeedStateRow,
    saved: SampleSeedSaveRow?,
    mapper: JsonMapper,
): SampleSeedPosition? {
    val id = sample.worldId
    if (world.id != id || world.ownerSubject.toString() != sample.ownerId || world.deletedAt != null ||
        (state.completed && (world.restricted || world.visibility != "private" || world.genre != null || world.ownerMetadataVersion != 0L || world.coverObjectKey != null)) ||
        draft.worldId != id || draft.name != sample.name || draft.description != sample.description || state.worldId != id ||
        state.creationHash != sampleCreationHash(inputHash) || sample.steps.isEmpty()) return null

    val sealed = world.currentRevisionId
    val n = if (sealed == null) draft.draftRevision else draft.draftRevision - 1
    if (n < 0 || n > sample.steps.size || state.graphVersion != n && !(n == 0L && state.graphVersion == -1L)) return null
    if (sealed == null && (draft.baseWorldRevisionId != null || saved != null)) return null
    if (sealed != null) {
        val request = sampleSaveRequest(sample)
        if (n != sample.steps.size.toLong() || draft.baseWorldRevisionId != sealed || saved == null ||
            saved.worldId != id || saved.requestKey != request.key || saved.revisionId != sealed ||
            saved.requestHash != sampleRequestHash("save", id, request, mapper) || !state.completed) return null
    }

    if (n == 0L && state.requestKey == sampleCreateKey(id)) {
        if (state.requestHash != state.creationHash || state.expectedDraftRevision != -1L ||
            (state.completed && state.graphVersion != 0L) || (!state.completed && state.graphVersion != -1L)) return null
    } else {
        val index = if (state.completed) n.toInt() - 1 else n.toInt()
        if (index !in sample.steps.indices) return null
        val request = sampleEditRequest(sample, index)
        if (state.requestKey != request.key || state.expectedDraftRevision != index.toLong() ||
            state.requestHash != sampleRequestHash("edit", id, request, mapper)) return null
    }
    return SampleSeedPosition(n.toInt(), sealed)
}