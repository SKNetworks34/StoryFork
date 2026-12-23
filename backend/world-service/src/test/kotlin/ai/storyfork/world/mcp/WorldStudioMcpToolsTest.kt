package ai.storyfork.world.mcp

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.auth.client.exception.CoreAuthException
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.EventSaveFailure
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.controller.InitialWorldAnalysisController
import ai.storyfork.world.domain.CARD_METADATA_KEYS
import ai.storyfork.world.domain.RELATION_METADATA_KEYS
import ai.storyfork.world.domain.WorldConflict
import ai.storyfork.world.domain.WorldMetadataInvalid
import ai.storyfork.world.domain.WorldNotFound
import ai.storyfork.world.domain.WorldRestoreBlocked
import ai.storyfork.world.domain.WorldStudioFailure
import ai.storyfork.world.service.AnalysisStorageUnconfirmed
import ai.storyfork.world.service.InitialWorldAnalysisRead
import ai.storyfork.world.service.InitialWorldAnalysisService
import ai.storyfork.world.service.InitialWorldApplicationService
import ai.storyfork.world.service.InitialWorldBasis
import ai.storyfork.world.service.InitialWorldReviewConflict
import ai.storyfork.world.service.PublicWorldService
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.service.dto.*
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest
import io.modelcontextprotocol.spec.McpSchema.CallToolResult
import io.modelcontextprotocol.spec.McpSchema.TextContent
import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.mockito.stubbing.Answer
import org.slf4j.LoggerFactory
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.transaction.TransactionSystemException
import org.springframework.web.client.RestClientException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

private val MEMBER: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
private val WORLD: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
private val ANALYSIS: UUID = UUID.fromString("33333333-3333-3333-3333-333333333333")
private val CANDIDATE: UUID = UUID.fromString("44444444-4444-4444-4444-444444444444")
private val APPLICATION: UUID = UUID.fromString("55555555-5555-5555-5555-555555555555")
private val REVISION: UUID = UUID.fromString("66666666-6666-6666-6666-666666666666")

private fun draft() = WorldDraftResponse(WORLD, 1, null, null, "달빛 세계", "설명", emptyList(), emptyList())
private fun revision() = WorldRevisionResponse(WORLD, REVISION, 1, "달빛 세계", "설명", null, null, emptyList(), null)
private fun publicWorld(cards: List<PublicWorldCardResponse> = emptyList(), relationships: List<PublicWorldRelationshipResponse> = emptyList()) =
    PublicWorldResponse(WORLD, "달빛 세계", "설명", "genre-01", "작가", "2026-11-13T00:00:00Z", 1, cards, relationships, "current")
private fun candidate() = InitialWorldCandidateOutput("c1", "card", "리라", "마법사", null, emptyList(), "source", emptyList(), null, "", "", "neutral")
private fun analysis(status: String) = InitialWorldAnalysisResponse(ANALYSIS, InitialWorldBasis(1, 0, null, "hash"), status, "current", null, emptyMap())
private fun receipt(status: String) = InitialWorldApplicationResponse(APPLICATION, status, 1, null, emptyList(), emptyList())

/** 메서드 이름마다 정상 답을 가진 Service 대역이다. 호출 인자는 테스트가 verify로 확인한다. */
private inline fun <reified T : Any> working(vararg results: Pair<String, () -> Any>): T {
    val byName = results.toMap()
    return mock(T::class.java, Answer { call -> byName[call.method.name]?.invoke() ?: RETURNS_DEFAULTS.answer(call) })
}

/** 어떤 Service 호출이든 [error]를 던지는 대역이다. */
private inline fun <reified T : Any> failing(error: Throwable): T = mock(T::class.java, Answer { throw error })

/** World Service를 직접 부르는 세계관 도구 18개를 Spring context 없이 실제 `@McpTool` 호출 경로로 확인한다. */
class WorldStudioMcpToolsTest {
    private val studio = working<WorldStudioService>(
        "list" to { emptyList<WorldStudioSummaryResponse>() }, "create" to ::draft, "draft" to ::draft, "edit" to ::draft,
        "save" to ::revision, "revision" to ::revision, "revisionSummaries" to { emptyList<WorldRevisionSummaryResponse>() },
        "publication" to { PublicationResponse(WORLD, "public", "genre-01", "2026-11-13T00:00:00Z", true) },
    )
    private val publicWorlds = working<PublicWorldService>(
        "list" to { PublicWorldPageResponse(emptyList(), 0, 24, 0) },
        "cards" to { PublicWorldCardSearchResponse(emptyList(), 0, 24, 0) },
        "detail" to { publicWorld() },
    )
    private val analyses = working<InitialWorldAnalysisService>(
        "analyze" to { InitialWorldAnalysisRead(analysis("completed"), null) },
        "get" to { InitialWorldAnalysisRead(analysis("completed"), null) },
        "list" to { emptyList<InitialWorldAnalysisResponse>() },
        "candidates" to { emptyList<InitialWorldStoredCandidate>() },
        "decide" to { InitialWorldDecisionRecord(CANDIDATE, "c1", 1, "approved", candidate()) },
    )
    private val applications = working<InitialWorldApplicationService>("apply" to { receipt("applied") }, "get" to { receipt("applied") })
    private val links = mock(WorkLinkClient::class.java)
    private val events = mock(EventClient::class.java)
    private val specs = toolsOver()
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()

    private val attached = mutableListOf<Pair<Logger, ListAppender<ILoggingEvent>>>()

    @AfterEach fun clear() {
        SecurityContextHolder.clearContext()
        attached.forEach { (logger, appender) -> logger.detachAppender(appender) }
    }

    private fun toolsOver(
        studio: WorldStudioService = this.studio, publicWorlds: PublicWorldService = this.publicWorlds,
        analyses: InitialWorldAnalysisService = this.analyses, applications: InitialWorldApplicationService = this.applications,
        links: WorkLinkClient = this.links, events: EventClient = this.events,
    ) = SyncMcpAnnotationProviders.statelessToolSpecifications(listOf<Any>(WorldStudioMcpTools(studio, publicWorlds, analyses, applications, links, events)))

    private fun signedIn(): McpTransportContext {
        SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken.authenticated("$MEMBER", null, emptyList())
        return mcpCallerContext()
    }

    private fun call(tool: String, args: Map<String, Any?>, context: McpTransportContext = McpTransportContext.EMPTY, from: List<SyncToolSpecification> = specs): CallToolResult =
        from.single { it.tool().name() == tool }.callHandler().apply(context, CallToolRequest.builder(tool).arguments(args).build())

    private fun CallToolResult.text() = (content().single() as TextContent).text()

    /** 성공해야 하는 호출의 응답 본문이다. */
    private fun ok(tool: String, args: Map<String, Any?> = userTools[tool] ?: publicTools.getValue(tool), from: List<SyncToolSpecification> = specs): String {
        val result = call(tool, args, signedIn(), from)
        assertNotEquals(true, result.isError(), "$tool ${result.text()}")
        return result.text()
    }

    private fun schema(tool: String) = specs.single { it.tool().name() == tool }.tool().inputSchema().toString()

    private fun noticed() = mockingDetails(events).invocations.filter { it.method.name == "save" }.map { it.arguments[0] as ContentEventRequest }
    private fun worldChanged() = ContentEventRequest(null, "content.mcp.world-changed", "$MEMBER", "world", "$WORLD")

    private fun capture(name: String): ListAppender<ILoggingEvent> {
        val logger = LoggerFactory.getLogger(name) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start(); logger.addAppender(it) }
        attached += logger to appender
        return appender
    }

    // 로그인이 필요한 도구마다 호출해 볼 수 있는 최소 유효 인자다.
    private val userTools: Map<String, Map<String, Any?>> = mapOf(
        "world_studio_list" to emptyMap(),
        "world_studio_create" to mapOf("request" to mapOf("name" to "달빛 세계", "id" to "$WORLD")),
        "world_studio_read" to mapOf("id" to "$WORLD"),
        "world_studio_edit_draft" to mapOf("id" to "$WORLD", "request" to mapOf("expectedDraftRevision" to 1, "name" to "달빛 세계", "description" to "설명")),
        "world_studio_save_revision" to mapOf("id" to "$WORLD", "request" to mapOf("expectedDraftRevision" to 1, "key" to "save-1")),
        "world_studio_update_publication" to mapOf("id" to "$WORLD", "request" to mapOf("visibility" to "public", "genre" to "genre-01")),
        "world_studio_revisions" to mapOf("id" to "$WORLD"),
        "world_studio_revision_read" to mapOf("id" to "$WORLD", "revisionId" to "$REVISION"),
        "world_analysis_create" to mapOf("worldId" to "$WORLD", "request" to mapOf("key" to "analyze-1", "expectedDraftRevision" to 1)),
        "world_analysis_list" to mapOf("worldId" to "$WORLD"),
        "world_analysis_read" to mapOf("worldId" to "$WORLD", "analysisId" to "$ANALYSIS"),
        "world_analysis_candidates" to mapOf("worldId" to "$WORLD", "analysisId" to "$ANALYSIS"),
        "world_analysis_decide" to mapOf("worldId" to "$WORLD", "analysisId" to "$ANALYSIS", "candidateId" to "$CANDIDATE",
            "request" to mapOf("key" to "decide-1", "expectedDecisionSequence" to 0, "action" to "approve", "editedCandidate" to null, "comment" to "")),
        "world_analysis_apply" to mapOf("worldId" to "$WORLD", "analysisId" to "$ANALYSIS",
            "request" to mapOf("key" to "apply-1", "expectedDraftRevision" to 1, "candidates" to listOf(mapOf("candidateId" to "$CANDIDATE", "decisionSequence" to 1)))),
        "world_analysis_application_read" to mapOf("worldId" to "$WORLD", "analysisId" to "$ANALYSIS", "applicationId" to "$APPLICATION"),
    )
    private val publicTools: Map<String, Map<String, Any?>> = mapOf(
        "world_studio_public_list" to emptyMap(),
        "world_studio_public_card_search" to mapOf("q" to "전쟁"),
        "world_studio_public_read" to mapOf("id" to "$WORLD"),
    )
    private val writeTools = setOf("world_studio_create", "world_studio_edit_draft", "world_studio_save_revision",
        "world_studio_update_publication", "world_analysis_apply")

    // ---- 도구 목록·스키마 ----

    @Test fun `exactly the eighteen world tools are registered and only the lookups are read-only`() {
        val names = setOf("world_studio_list", "world_studio_create", "world_studio_read", "world_studio_edit_draft", "world_studio_save_revision",
            "world_studio_update_publication", "world_studio_revisions", "world_studio_revision_read", "world_studio_public_list",
            "world_studio_public_card_search", "world_studio_public_read", "world_analysis_create", "world_analysis_list", "world_analysis_read",
            "world_analysis_candidates", "world_analysis_decide", "world_analysis_apply", "world_analysis_application_read")

        assertEquals(18, specs.size)
        assertEquals(names, specs.map { it.tool().name() }.toSet())
        assertEquals(names, userTools.keys + publicTools.keys)
        assertEquals(setOf("world_studio_list", "world_studio_read", "world_studio_revisions", "world_studio_revision_read",
            "world_studio_public_list", "world_studio_public_read", "world_studio_public_card_search", "world_analysis_list", "world_analysis_read",
            "world_analysis_candidates", "world_analysis_application_read"),
            specs.filter { it.tool().annotations()?.readOnlyHint() == true }.map { it.tool().name() }.toSet())
    }

    @Test fun `no tool takes a member id because the caller comes only from the verified token`() {
        for (spec in specs) {
            val names = (spec.tool().inputSchema()["properties"] as Map<*, *>).keys.map { it.toString().lowercase() }

            assertTrue(names.none { "member" in it || "owner" in it || "principal" in it || "context" in it }, "${spec.tool().name()} $names")
        }
    }

    @Test fun `the edit tool describes the semanticMetadata keys World accepts and the optional episodes`() {
        val tool = specs.single { it.tool().name() == "world_studio_edit_draft" }.tool()
        val input = schema("world_studio_edit_draft")

        for (key in CARD_METADATA_KEYS + RELATION_METADATA_KEYS) assertTrue(key in input, key)
        assertTrue("관계의 허용 키는 ${RELATION_METADATA_KEYS.joinToString("·")}뿐이다" in input, input)
        assertTrue("semanticMetadata" in tool.description() && "통째로 덮어쓴다" in tool.description(), tool.description())
        assertTrue("episode" in input && "relationshipEpisodes" in input, input)
        assertTrue("episode" in schema("world_studio_read"), schema("world_studio_read"))
    }

    // ---- WorldStudio ----

    @Test fun `world_studio_list forwards the caller and adds each linked work id`() {
        val other = UUID.randomUUID()
        `when`(studio.list(MEMBER)).thenReturn(listOf(WorldStudioSummaryResponse(WORLD, "달빛 세계", "", 1, "current"), WorldStudioSummaryResponse(other, "별", "", 1, "current")))
        `when`(links.linkedWorkIds(listOf(WORLD, other))).thenReturn(mapOf(WORLD to "w1"))

        val text = ok("world_studio_list")

        assertTrue("\"linkedWorkId\":\"w1\"" in text && "\"linkedWorkId\":null" in text, text)
        verify(studio).list(MEMBER)
    }

    @Test fun `world_studio_list asks Content for linked works at most a hundred worlds at a time`() {
        val ids = List(150) { UUID.randomUUID() }
        `when`(studio.list(MEMBER)).thenReturn(ids.map { WorldStudioSummaryResponse(it, "w", "", 1, "current") })
        `when`(links.linkedWorkIds(ids.take(100))).thenReturn(mapOf(ids.first() to "first"))
        `when`(links.linkedWorkIds(ids.drop(100))).thenReturn(mapOf(ids.last() to "last"))

        val text = ok("world_studio_list")

        assertTrue("\"linkedWorkId\":\"first\"" in text && "\"linkedWorkId\":\"last\"" in text, text)
    }

    @Test fun `world_studio_create and read forward the caller and the same input and add the linked work id`() {
        `when`(links.linkedWorkIds(listOf(WORLD))).thenReturn(mapOf(WORLD to "w1"))

        val created = ok("world_studio_create", mapOf("request" to mapOf("name" to "달빛 세계", "description" to "설명", "id" to "$WORLD")))
        val read = ok("world_studio_read")

        for (text in listOf(created, read)) assertTrue("\"linkedWorkId\":\"w1\"" in text, text)
        verify(studio).create(MEMBER, CreateWorldRequest("달빛 세계", "설명", WORLD))
        // 생략 인자 그대로다: 최신 회차, 관계 저장 미완료는 막고(allowIncomplete=false), 관계를 싣는다(summary=false).
        verify(studio).draft(WORLD, MEMBER, null, false, false)
    }

    @Test fun `world_studio_create may omit the id and the request DTO then supplies a fresh one`() {
        ok("world_studio_create", mapOf("request" to mapOf("name" to "달빛 세계")))

        val sent = mockingDetails(studio).invocations.single { it.method.name == "create" }.arguments[1] as CreateWorldRequest
        assertEquals("달빛 세계", sent.name)
        assertEquals("", sent.description)
    }

    @Test fun `world_studio_read reads relations as of the optional episode and rejects a malformed one before the service`() {
        ok("world_studio_read", mapOf("id" to "$WORLD", "episode" to "3"))

        verify(studio).draft(WORLD, MEMBER, 3, false, false)
        for (bad in listOf("0", "-1", "abc", "1.5")) {
            val failed = call("world_studio_read", mapOf("id" to "$WORLD", "episode" to bad), signedIn())

            assertEquals(listOf("HTTP 422 WORLD_INPUT_INVALID", "이름·내용 길이, 카드·관계 ID와 입력 값을 확인하세요."), failed.text().lines(), bad)
        }
        verifyNoMoreInteractions(studio)
    }

    @Test fun `another member's world is a 404, a stale revision is a 409 and unfinished relationships are a 503`() {
        `when`(studio.draft(WORLD, MEMBER)).thenThrow(WorldNotFound())
        `when`(studio.edit(WORLD, MEMBER, EditWorldDraftRequest(1, "달빛 세계", "설명"))).thenThrow(WorldConflict())

        assertEquals("HTTP 404 WORLD_NOT_FOUND", call("world_studio_read", userTools.getValue("world_studio_read"), signedIn()).text().lines().first())
        assertEquals("HTTP 409 WORLD_CONFLICT", call("world_studio_edit_draft", userTools.getValue("world_studio_edit_draft"), signedIn()).text().lines().first())
        doThrow(WorldStudioFailure.incomplete()).`when`(studio).draft(WORLD, MEMBER)
        assertEquals("HTTP 503 RELATIONSHIP_WRITE_INCOMPLETE", call("world_studio_read", userTools.getValue("world_studio_read"), signedIn()).text().lines().first())
        assertEquals(emptyList<ContentEventRequest>(), noticed())
    }

    @Test fun `world_studio_edit_draft binds nested input and a same-key retry reaches the service unchanged`() {
        val lira = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val moon = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val relation = UUID.fromString("99999999-9999-9999-9999-999999999999")
        val request = EditWorldDraftRequest(3, "달빛 세계", "설명",
            listOf(CardPayload(lira, "리라", "마법사", "character", "basic", tags = listOf("주인공"), semanticMetadata = mapOf("revealFromEpisode" to 2))),
            listOf(RelationshipPayload(relation, lira, moon, "structural", label = "남매")), "edit-1", true, 2, mapOf(relation to 5))
        val args = mapOf("id" to "$WORLD", "request" to mapOf(
            "expectedDraftRevision" to 3, "name" to "달빛 세계", "description" to "설명", "key" to "edit-1", "replace" to true, "episode" to 2,
            "cards" to listOf(mapOf("id" to "$lira", "title" to "리라", "body" to "마법사", "cardType" to "character", "areaCode" to "basic",
                "tags" to listOf("주인공"), "semanticMetadata" to mapOf("revealFromEpisode" to 2))),
            "relationships" to listOf(mapOf("id" to "$relation", "sourceCardId" to "$lira", "targetCardId" to "$moon", "category" to "structural", "label" to "남매")),
            "relationshipEpisodes" to mapOf("$relation" to 5)))

        repeat(2) { ok("world_studio_edit_draft", args) }

        verify(studio, times(2)).edit(WORLD, MEMBER, request, false)
    }

    @Test fun `a decimal or string relationship episode reaches the service as an invalid episode instead of being rounded`() {
        val relation = UUID.fromString("99999999-9999-9999-9999-999999999999")
        val request = EditWorldDraftRequest(3, "달빛 세계", "", key = "edit-3", relationshipEpisodes = mapOf(relation to 0)) // 0은 회차 검증이 거절한다(422)

        for (value in listOf<Any>(2.7, "3"))
            ok("world_studio_edit_draft", mapOf("id" to "$WORLD", "request" to mapOf("expectedDraftRevision" to 3, "name" to "달빛 세계", "description" to "",
                "key" to "edit-3", "relationshipEpisodes" to mapOf("$relation" to value))))

        verify(studio, times(2)).edit(WORLD, MEMBER, request)
    }

    @Test fun `save, publication and revision tools forward the ids, the caller and the same input`() {
        `when`(studio.revisionSummaries(WORLD, MEMBER)).thenReturn(listOf(WorldRevisionSummaryResponse(WORLD, REVISION, 1, "달빛 세계", "2026-11-13T00:00:00Z")))

        assertTrue("\"revisionNo\":1" in ok("world_studio_save_revision"))
        assertTrue("\"listed\":true" in ok("world_studio_update_publication"))
        assertTrue("\"revisionNo\":1" in ok("world_studio_revisions"))
        assertTrue("\"revisionId\":\"$REVISION\"" in ok("world_studio_revision_read"))

        verify(studio).save(WORLD, MEMBER, SaveWorldRequest(1, "save-1"))
        verify(studio).publication(WORLD, MEMBER, PublicationRequest("public", "genre-01"))
        verify(studio).revisionSummaries(WORLD, MEMBER)
        verify(studio).revision(WORLD, MEMBER, REVISION)
    }

    @Test fun `draft, revision and public responses give the AI other for a custom card category and drop memory reviews`() {
        val custom = CardPayload(UUID.randomUUID(), "단서", "본문", "category-01", "basic",
            semanticMetadata = mapOf("manuscriptBuild" to mapOf("memoryReviews" to mapOf("1" to mapOf("versionId" to "v1", "text" to "검토 글")))))
        val hero = CardPayload(UUID.randomUUID(), "길동", "본문", "character", "basic")
        val saved = revision().copy(cards = listOf(SavedCardResponse(UUID.randomUUID(), 1, null, custom)))
        `when`(studio.draft(WORLD, MEMBER)).thenReturn(draft().copy(cards = listOf(custom, hero)))
        `when`(studio.save(WORLD, MEMBER, SaveWorldRequest(1, "save-1"))).thenReturn(saved)
        `when`(studio.revision(WORLD, MEMBER, REVISION)).thenReturn(saved)
        `when`(publicWorlds.detail(WORLD)).thenReturn(publicWorld(listOf(
            PublicWorldCardResponse(UUID.randomUUID(), "단서", "본문", "category-01", emptyList(), emptyList()),
            PublicWorldCardResponse(UUID.randomUUID(), "길동", "본문", "character", emptyList(), emptyList()))))

        val texts = listOf("world_studio_read", "world_studio_save_revision", "world_studio_revision_read", "world_studio_public_read").map { ok(it) }

        for (text in texts) {
            assertTrue("\"cardType\":\"other\"" in text, text)
            assertFalse("category-01" in text || "memoryReviews" in text, text)
        }
        assertTrue("\"cardType\":\"character\"" in texts.first() && "\"cardType\":\"character\"" in texts.last())
    }

    // ---- 공개 세계관 ----

    @Test fun `public tools need no caller and forward their optional arguments unchanged`() {
        for ((tool, args) in listOf("world_studio_public_list" to emptyMap(),
            "world_studio_public_list" to mapOf("genre" to "genre-01", "page" to "1", "size" to "10"),
            "world_studio_public_card_search" to mapOf("q" to "전쟁", "page" to "1", "size" to "50"),
            "world_studio_public_read" to mapOf("id" to "$WORLD"))) {
            val result = call(tool, args)

            assertNotEquals(true, result.isError(), "$tool ${result.text()}")
        }

        verify(publicWorlds).list(null, null, null, null, true)
        verify(publicWorlds).list("genre-01", null, "1", "10", true)
        verify(publicWorlds).cards("전쟁", "1", "50")
        verify(publicWorlds).detail(WORLD, true)
        verifyNoInteractions(studio, links, events)
    }

    @Test fun `public read filters cards and relationships by cardIds and rejects bad values before reading`() {
        val cards = listOf(CANDIDATE, APPLICATION, REVISION).map { PublicWorldCardResponse(it, "$it", "본문", "character", emptyList(), emptyList()) }
        val inside = PublicWorldRelationshipResponse(UUID.randomUUID(), CANDIDATE, APPLICATION, "안쪽")
        val outside = PublicWorldRelationshipResponse(UUID.randomUUID(), APPLICATION, REVISION, "바깥")
        `when`(publicWorlds.detail(WORLD)).thenReturn(publicWorld(cards, listOf(inside, outside)))
        val missing = UUID.randomUUID()

        val partial = ok("world_studio_public_read", mapOf("id" to "$WORLD", "cardIds" to "$CANDIDATE,$APPLICATION,$missing"))

        assertTrue("\"id\":\"$CANDIDATE\"" in partial && "\"id\":\"$APPLICATION\"" in partial && "안쪽" in partial, partial)
        assertFalse("$REVISION" in partial || "$missing" in partial || "바깥" in partial, partial)
        ok("world_studio_public_read", mapOf("id" to "$WORLD", "cardIds" to List(50) { "$CANDIDATE" }.joinToString(",")))
        verify(publicWorlds, times(2)).detail(WORLD, true)
        for (value in listOf("", "  ", "nope", "1-1-1-1-1", "$CANDIDATE,", ",$CANDIDATE", List(51) { "$CANDIDATE" }.joinToString(","))) {
            val result = call("world_studio_public_read", mapOf("id" to "$WORLD", "cardIds" to value))

            assertEquals(listOf("HTTP 422", "cardIds 값을 확인해 주세요."), result.text().lines(), value)
        }
        verifyNoMoreInteractions(publicWorlds)
    }

    // ---- 분석·반영 ----

    @Test fun `analysis tools forward the ids, the caller and the same input`() {
        `when`(analyses.list(WORLD, MEMBER)).thenReturn(listOf(analysis("completed")))

        assertTrue("\"analysisId\":\"$ANALYSIS\"" in ok("world_analysis_create"))
        assertTrue("\"analysisId\":\"$ANALYSIS\"" in ok("world_analysis_list"))
        assertTrue("\"analysisId\":\"$ANALYSIS\"" in ok("world_analysis_read"))
        assertEquals("[]", ok("world_analysis_candidates"))
        assertTrue("\"status\":\"applied\"" in ok("world_analysis_application_read"))

        verify(analyses).analyze(WORLD, MEMBER, InitialWorldAnalysisRequest("analyze-1", 1))
        verify(analyses).list(WORLD, MEMBER)
        verify(analyses).get(WORLD, MEMBER, ANALYSIS)
        verify(analyses).candidates(WORLD, MEMBER, ANALYSIS)
        verify(applications).get(WORLD, MEMBER, ANALYSIS, APPLICATION)
    }

    @Test fun `world_analysis_create reports failed as 502 and unknown as 503 with the stored failure code like the controller`() {
        for ((status, http) in mapOf("failed" to 502, "unknown" to 503)) {
            `when`(analyses.analyze(WORLD, MEMBER, InitialWorldAnalysisRequest("analyze-1", 1))).thenReturn(InitialWorldAnalysisRead(analysis(status), "AI_OUTPUT_INVALID"))

            val result = call("world_analysis_create", userTools.getValue("world_analysis_create"), signedIn())

            assertEquals(true, result.isError(), status)
            val lines = result.text().lines()
            assertEquals("HTTP $http AI_OUTPUT_INVALID", lines.first(), status)
            // 본문 DTO 대신 판단에 필요한 사실(상태·분석 ID)을 알려 모델이 world_analysis_read로 이어 갈 수 있게 한다.
            assertTrue(lines.drop(1).joinToString(" ").let { status in it && "$ANALYSIS" in it && "world_analysis_read" in it }, result.text())
        }
    }

    @Test fun `world_analysis_read returns running, failed and unknown analyses as plain bodies`() {
        for (status in listOf("running", "failed", "unknown")) {
            `when`(analyses.get(WORLD, MEMBER, ANALYSIS)).thenReturn(InitialWorldAnalysisRead(analysis(status), "AI_TIMEOUT"))

            assertTrue("\"executionStatus\":\"$status\"" in ok("world_analysis_read"))
        }
    }

    @Test fun `world_analysis_decide binds an edited or null candidate and forwards the same input`() {
        val edited = candidate().copy(title = "리라 고침")
        val editArgs = userTools.getValue("world_analysis_decide") + mapOf("request" to mapOf(
            "key" to "decide-2", "expectedDecisionSequence" to 1, "action" to "edit", "comment" to "문장을 다듬었어요", "editedCandidate" to mapOf(
                "localRef" to "c1", "type" to "card", "title" to "리라 고침", "text" to "마법사", "subjectId" to null, "relatedEntityIds" to emptyList<String>(),
                "provenance" to "source", "evidence" to emptyList<Any>(), "relation" to null, "condition" to "", "timeText" to "", "polarity" to "neutral")))

        assertTrue("\"state\":\"approved\"" in ok("world_analysis_decide", editArgs))
        ok("world_analysis_decide")

        verify(analyses).decide(WORLD, MEMBER, ANALYSIS, CANDIDATE, InitialWorldDecisionRequest("decide-2", 1, "edit", edited, "문장을 다듬었어요"))
        verify(analyses).decide(WORLD, MEMBER, ANALYSIS, CANDIDATE, InitialWorldDecisionRequest("decide-1", 0, "approve", null, ""))
    }

    @Test fun `world_analysis_apply returns the receipt while applying or applied and reports other states as 503 without a notice`() {
        val request = InitialWorldApplicationRequest("apply-1", 1, listOf(InitialWorldSelection(CANDIDATE, 1)))
        for (status in listOf("applied", "applying")) {
            `when`(applications.apply(WORLD, MEMBER, ANALYSIS, request)).thenReturn(receipt(status))

            assertTrue("\"status\":\"$status\"" in ok("world_analysis_apply"))
        }
        for (status in listOf("failed", "unknown")) {
            `when`(applications.apply(WORLD, MEMBER, ANALYSIS, request)).thenReturn(receipt(status))

            val result = call("world_analysis_apply", userTools.getValue("world_analysis_apply"), signedIn())

            assertEquals(true, result.isError(), status)
            val lines = result.text().lines()
            assertEquals("HTTP 503", lines.first(), status)
            assertTrue(lines.drop(1).joinToString(" ").let { status in it && "$APPLICATION" in it && "world_analysis_application_read" in it }, result.text())
        }
        assertEquals(listOf(worldChanged(), worldChanged()), noticed())
    }

    // ---- 연결 소설·변경 알림 ----

    @Test fun `world_studio_list is a 502 tool error when linked works cannot be read, never unlinked worlds`() {
        `when`(studio.list(MEMBER)).thenReturn(listOf(WorldStudioSummaryResponse(WORLD, "달빛 세계", "", 1, "current")))
        for (error in listOf(ContentFailure(502, "Content 연동에 실패했습니다."), RestClientException("bad body 원고"))) {
            val result = call("world_studio_list", userTools.getValue("world_studio_list"), signedIn(), toolsOver(links = failing<WorkLinkClient>(error)))

            assertEquals(listOf("HTTP 502", "연결된 소설을 확인하지 못했어요."), result.text().lines(), error.javaClass.simpleName)
        }
    }

    @Test fun `create, read and edit_draft still answer when linked works cannot be read, say so, and the writes notify once`() {
        val logs = capture("ai.storyfork.world.mcp.WorldStudioMcpTools")
        for (error in listOf(ContentFailure(502, "Content 연동에 실패했습니다."), RestClientException("bad body 원고"))) {
            val tools = toolsOver(links = failing<WorkLinkClient>(error))
            for ((tool, notices) in listOf("world_studio_create" to listOf(worldChanged()), "world_studio_read" to emptyList(), "world_studio_edit_draft" to listOf(worldChanged()))) {
                clearInvocations(events)
                logs.list.clear()

                val draft = json.readTree(ok(tool, from = tools))

                assertEquals("달빛 세계", draft.path("name").asString(), tool)
                assertTrue(draft.path("linkedWorkId").isNull, "$tool $draft")
                assertTrue(draft.path("linkedWorkUnavailable").asBoolean(false), "$tool $draft")
                assertEquals(notices, noticed(), tool)
                val line = logs.list.single()
                assertTrue(error.javaClass.name in line.formattedMessage, line.formattedMessage)
                assertFalse("원고" in line.formattedMessage || "Content 연동" in line.formattedMessage, line.formattedMessage)
                assertNull(line.throwableProxy)
            }
        }
    }

    @Test fun `a successful linked work lookup adds no unavailable flag, and neither does the REST body`() {
        // 연결이 없는 성공(null)과 있는 성공 모두 새 필드가 없다.
        for (linked in listOf(emptyMap(), mapOf(WORLD to "w1"))) {
            `when`(links.linkedWorkIds(listOf(WORLD))).thenReturn(linked)
            for (tool in listOf("world_studio_create", "world_studio_read", "world_studio_edit_draft")) {
                val text = ok(tool)
                assertFalse("linkedWorkUnavailable" in text, "$tool $text")
            }
        }
        // REST도 같은 DTO를 쓴다. null을 싣는 mapper에서도 채우지 않으면 빠진다.
        assertFalse("linkedWorkUnavailable" in json.writeValueAsString(draft()))
    }

    @Test fun `only the five write tools record exactly one world change notice for the caller`() {
        val notices = (userTools + publicTools).keys.associateWith { tool ->
            clearInvocations(events)
            ok(tool)
            noticed()
        }

        assertEquals(writeTools, notices.filterValues { it.isNotEmpty() }.keys)
        for (tool in writeTools) assertEquals(listOf(worldChanged()), notices.getValue(tool), tool)
    }

    @Test fun `a failed write records no notice`() {
        val tools = toolsOver(studio = failing<WorldStudioService>(WorldConflict()), applications = failing<InitialWorldApplicationService>(WorldConflict()))

        for (tool in writeTools) assertEquals(true, call(tool, userTools.getValue(tool), signedIn(), tools).isError(), tool)
        assertEquals(emptyList<ContentEventRequest>(), noticed())
    }

    @Test fun `a failed notice is logged by type only, is not retried and never fails the tool`() {
        val logs = capture("ai.storyfork.world.mcp.WorldStudioMcpTools")
        for (error in listOf(EventSaveFailure(definitive = false), IllegalStateException("원고 본문 일부"))) {
            val broken = failing<EventClient>(error)
            logs.list.clear()

            ok("world_studio_save_revision", from = toolsOver(events = broken))

            val line = logs.list.single()
            assertTrue(error.javaClass.name in line.formattedMessage && "$WORLD" in line.formattedMessage, line.formattedMessage)
            assertFalse("원고" in line.formattedMessage, line.formattedMessage)
            assertNull(line.throwableProxy)
            assertEquals(1, mockingDetails(broken).invocations.size)
        }
    }

    // ---- 인증·인자·오류 ----

    @Test fun `a user tool without a caller is a 401 tool error and never reaches a service`() {
        for ((tool, args) in userTools) {
            val result = call(tool, args)

            assertEquals(true, result.isError(), tool)
            assertEquals("HTTP 401 AUTHENTICATION_REQUIRED", result.text().lines().first(), tool)
        }
        verifyNoInteractions(studio, publicWorlds, analyses, applications, links, events)
    }

    @Test fun `a malformed UUID argument is a 400 like the controller's path binding and never reaches a service`() {
        val malformed = mapOf(
            "world_studio_read" to mapOf("id" to "not-a-uuid"),
            "world_studio_public_read" to mapOf("id" to "not-a-uuid"),
            "world_analysis_read" to mapOf("worldId" to "$WORLD", "analysisId" to "not-a-uuid"),
            "world_analysis_decide" to userTools.getValue("world_analysis_decide") + mapOf("candidateId" to "not-a-uuid"),
        )
        for ((tool, args) in malformed) {
            val result = call(tool, args, signedIn())

            assertEquals(listOf("HTTP 400", "요청 형식과 필수 항목을 확인해 주세요."), result.text().lines(), tool)
        }
        verifyNoInteractions(studio, publicWorlds, analyses, applications, links, events)
    }

    // REST의 WorldStudioExceptionHandler·ContentExceptionHandler와 같은 상태·코드·detail이어야 한다.
    private val failures: List<Pair<Throwable, List<String>>> = listOf(
        WorldStudioFailure.migration() to listOf("HTTP 409 RELATIONSHIP_MIGRATION_REQUIRED", "기존 세계관은 관계 저장소 전환 승인이 필요합니다. 기존 데이터는 변경하지 않았습니다."),
        WorldStudioFailure.incomplete() to listOf("HTTP 503 RELATIONSHIP_WRITE_INCOMPLETE", "관계 저장이 미완료입니다. 동일한 요청 키와 입력으로 다시 시도하세요. 현재 관계도를 최신으로 표시하지 않습니다."),
        WorldStudioFailure.mismatch() to listOf("HTTP 409 RELATIONSHIP_VERSION_MISMATCH", "요청한 세계관과 관계 상태가 일치하지 않습니다. 입력을 보존하고 저장 상태를 확인하세요."),
        WorldStudioFailure.unavailable() to listOf("HTTP 503 RELATIONSHIP_STORE_UNAVAILABLE", "관계 저장소에 연결하지 못했습니다. 저장 완료로 처리하지 않았습니다. 같은 입력으로 다시 시도하세요."),
        WorldNotFound() to listOf("HTTP 404 WORLD_NOT_FOUND", "세계관을 찾을 수 없습니다."),
        WorldConflict() to listOf("HTTP 409 WORLD_CONFLICT", "다른 편집본 또는 저장 요청과 충돌했습니다. 입력을 보존하고 상태를 확인하세요."),
        WorldRestoreBlocked(listOf("리라", "")) to listOf("HTTP 409 WORLD_RESTORE_BLOCKED",
            "이 버전으로 되돌리면 사라지는 설정에 이어진 관계가 있어요: 리라, 이름 없는 설정. 관계를 먼저 지운 뒤 다시 시도하세요."),
        WorldMetadataInvalid("카드 $WORLD: semanticMetadata 키 'color'는 허용되지 않습니다.") to
            listOf("HTTP 422 WORLD_INPUT_INVALID", "카드 $WORLD: semanticMetadata 키 'color'는 허용되지 않습니다."),
        InitialWorldReviewConflict("ANALYSIS_STALE") to listOf("HTTP 409 ANALYSIS_STALE", "원본이 변경되었습니다. 재분석 후 검토하세요."),
        InitialWorldReviewConflict("ANALYSIS_NOT_COMPLETED") to listOf("HTTP 409 ANALYSIS_NOT_COMPLETED", "완료된 분석 후보만 처리할 수 있습니다."),
        // 입력 원문이 섞일 수 있는 예외 메시지는 되돌려 주지 않는다.
        IllegalArgumentException("원고 본문 일부") to listOf("HTTP 422 WORLD_INPUT_INVALID", "이름·내용 길이, 카드·관계 ID와 입력 값을 확인하세요."),
        DataAccessResourceFailureException("jdbc 원고 본문 일부") to listOf("HTTP 503 WORLD_WRITE_UNCONFIRMED", "저장 완료를 확인하지 못했습니다. 입력을 보존하고 동일 요청으로 다시 시도하세요."),
        TransactionSystemException("tx 원고 본문 일부") to listOf("HTTP 503 WORLD_WRITE_UNCONFIRMED", "저장 완료를 확인하지 못했습니다. 입력을 보존하고 동일 요청으로 다시 시도하세요."),
        ContentFailure(502, "Content 연동에 실패했습니다.") to listOf("HTTP 502", "Content 연동에 실패했습니다."),
        ContentFailure(409, "크레딧이 부족합니다.", "INSUFFICIENT_CREDIT") to listOf("HTTP 409 INSUFFICIENT_CREDIT", "크레딧이 부족합니다."),
        CoreAuthException(503, "CORE_CREDIT_UNAVAILABLE", "크레딧 서비스를 사용할 수 없습니다.") to
            listOf("HTTP 503 CORE_CREDIT_UNAVAILABLE", "크레딧 서비스를 사용할 수 없습니다."),
        IllegalStateException("원고 본문 일부") to listOf("HTTP 500", "요청을 처리하지 못했어요."),
    )

    @Test fun `every tool turns service failures into the same status, code and detail as the HTTP API`() {
        for ((error, lines) in failures) {
            val tools = toolsOver(failing<WorldStudioService>(error), failing<PublicWorldService>(error),
                failing<InitialWorldAnalysisService>(error), failing<InitialWorldApplicationService>(error))
            for ((tool, args) in userTools + publicTools) {
                val result = call(tool, args, signedIn(), tools)

                assertEquals(true, result.isError(), tool)
                assertEquals(lines, result.text().lines(), "$tool ${error.javaClass.simpleName}")
            }
        }
    }

    @Test fun `unconfirmed analysis storage answers like the REST controller`() {
        val error = AnalysisStorageUnconfirmed(WORLD, ANALYSIS)
        val rest = InitialWorldAnalysisController(analyses).storage(error)
        `when`(analyses.analyze(WORLD, MEMBER, InitialWorldAnalysisRequest("analyze-1", 1))).thenThrow(error)

        val lines = call("world_analysis_create", userTools.getValue("world_analysis_create"), signedIn()).text().lines()

        assertEquals(listOf("HTTP ${rest.statusCode.value()} ${rest.body!!.code}", rest.body!!.detail), lines)
    }

    @Test fun `an unknown failure is a bare 500 whose log carries no message`() {
        val logs = capture("ai.storyfork.world.mcp.WorldMcpErrors")

        call("world_studio_revisions", userTools.getValue("world_studio_revisions"), signedIn(),
            toolsOver(studio = failing<WorldStudioService>(IllegalStateException("원고 본문 일부"))))

        val line = logs.list.single()
        assertTrue(IllegalStateException::class.java.name in line.formattedMessage, line.formattedMessage)
        assertFalse("원고" in line.formattedMessage, line.formattedMessage)
        assertNull(line.throwableProxy)
    }
}
