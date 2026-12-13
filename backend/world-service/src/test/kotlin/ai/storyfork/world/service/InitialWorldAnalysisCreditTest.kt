package ai.storyfork.world.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.auth.service.CoreCreditService
import ai.storyfork.world.client.InitialWorldExtractionClient
import ai.storyfork.world.service.dto.InitialWorldAnalysisRequest
import ai.storyfork.world.studio.entity.InitialWorldAnalysis
import ai.storyfork.world.studio.entity.StudioWorld
import ai.storyfork.world.studio.entity.WorldDraft
import ai.storyfork.world.studio.entity.WorldRelationshipState
import ai.storyfork.world.studio.repository.InitialWorldAnalysisRepository
import ai.storyfork.world.studio.repository.InitialWorldApplicationItemRepository
import ai.storyfork.world.studio.repository.InitialWorldCandidateRepository
import ai.storyfork.world.studio.repository.InitialWorldDecisionRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldDraftRepository
import ai.storyfork.world.studio.repository.WorldRelationshipStateRepository
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

/** 예약 실패(잔액 부족) 뒤에도 분석 행이 running으로 남지 않고 failed가 된다. */
class InitialWorldAnalysisCreditTest {
    private val studio = mock(WorldStudioService::class.java)
    private val worlds = mock(StudioWorldRepository::class.java)
    private val drafts = mock(WorldDraftRepository::class.java)
    private val states = mock(WorldRelationshipStateRepository::class.java)
    private val analyses = mock(InitialWorldAnalysisRepository::class.java)
    private val candidates = mock(InitialWorldCandidateRepository::class.java)
    private val decisions = mock(InitialWorldDecisionRepository::class.java)
    private val applicationItems = mock(InitialWorldApplicationItemRepository::class.java)
    private val ai = mock(InitialWorldExtractionClient::class.java)
    private val credits = mock(CoreCreditService::class.java)
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val clock = Clock.fixed(Instant.parse("2026-12-13T00:00:00Z"), ZoneOffset.UTC)
    private val manager = mock(PlatformTransactionManager::class.java).also {
        `when`(it.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
    }
    private val service = InitialWorldAnalysisService(
        studio, worlds, drafts, states, analyses, candidates, ai, mapper, decisions, applicationItems, credits, manager, clock,
    )
    private val worldId = UUID.randomUUID()
    private val actor = UUID.randomUUID()
    private val world = StudioWorld(id = worldId, ownerSubject = actor)
    private val draftRevision = 3L

    private fun inputFor(analysisId: UUID) = InitialWorldInput(
        "initial-world.v1", analysisId, worldId,
        InitialWorldBasis(draftRevision, 1, null, "hash"),
        listOf(InitialWorldSource("world:$worldId:description", worldId, "description", "설명", "th")),
        emptyList(),
    )

    @Test fun `insufficient credit marks the prepared analysis failed then rethrows`() {
        var saved: InitialWorldAnalysis? = null
        `when`(analyses.findByWorldIdAndRequestKey(worldId, "pay")).thenReturn(null)
        `when`(studio.prepareInitialWorldInput(org.mockito.ArgumentMatchers.eq(worldId) ?: worldId, org.mockito.ArgumentMatchers.eq(actor) ?: actor, any(UUID::class.java) ?: UUID.randomUUID()))
            .thenAnswer { inputFor(it.arguments[2] as UUID) }
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val action = invocation.arguments[2] as (InitialWorldInput) -> Any
            action(invocation.arguments[1] as InitialWorldInput)
        }.`when`(studio).withInitialWorldInput(
            any(UUID::class.java) ?: actor,
            any(InitialWorldInput::class.java) ?: inputFor(UUID.randomUUID()),
            org.mockito.ArgumentMatchers.any<(InitialWorldInput) -> Any>() ?: { it },
        )
        `when`(worlds.lockOwned(worldId, actor)).thenReturn(world)
        `when`(analyses.saveAndFlush(any(InitialWorldAnalysis::class.java))).thenAnswer {
            saved = it.arguments[0] as InitialWorldAnalysis
            saved
        }
        `when`(analyses.findById(any(UUID::class.java) ?: UUID.randomUUID())).thenAnswer { Optional.ofNullable(saved) }
        `when`(drafts.findById(worldId)).thenReturn(Optional.of(WorldDraft(worldId, draftRevision = draftRevision)))
        `when`(states.findById(worldId)).thenReturn(
            Optional.of(WorldRelationshipState(worldId, graphVersion = 1, creationHash = "c", requestKey = "k", requestHash = "h", completed = true)),
        )
        `when`(
            decisions.findAllByWorldIdAndAnalysisIdOrderByCandidateIdAscSequenceAsc(
                any(UUID::class.java) ?: worldId,
                any(UUID::class.java) ?: worldId,
            ),
        ).thenReturn(emptyList())
        doThrow(ContentFailure(409, "크레딧이 부족합니다.", "INSUFFICIENT_CREDIT"))
            .`when`(credits).reserve(any(String::class.java) ?: "", any(String::class.java) ?: "", any(BigDecimal::class.java) ?: BigDecimal.ONE)

        val error = assertThrows(ContentFailure::class.java) {
            service.analyze(worldId, actor, InitialWorldAnalysisRequest("pay", draftRevision))
        }

        assertEquals(409, error.status)
        assertEquals("INSUFFICIENT_CREDIT", error.code)
        assertEquals("failed", saved!!.executionStatus)
        assertEquals("INSUFFICIENT_CREDIT", saved!!.failureCode)
    }
}
