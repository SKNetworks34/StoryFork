package ai.storyfork.world.mcp

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.domain.aiCardType
import ai.storyfork.world.domain.episodeFromText
import ai.storyfork.world.domain.withMemoryReviews
import ai.storyfork.world.service.InitialWorldAnalysisService
import ai.storyfork.world.service.InitialWorldApplicationService
import ai.storyfork.world.service.PublicWorldService
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.service.dto.*
import io.modelcontextprotocol.common.McpTransportContext
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

private val log = LoggerFactory.getLogger("ai.storyfork.world.mcp.WorldStudioMcpTools")

/**
 * 세계관(WorldStudio)·공개 세계관·분석·승인 반영 도구 18개다(DEC-72, docs/design/world-service-extraction-contract.md).
 * World Service를 직접 부르는 어댑터이며 새 규칙·인가를 두지 않는다. 도구 이름·설명·입력·응답·오류 형식은 Content `WorldStudioMcpTools`와 같고,
 * Content의 같은 도구를 지울 때(#89)까지 두 곳을 함께 고친다.
 */
@Component
class WorldStudioMcpTools(
    private val studio: WorldStudioService,
    private val publicWorlds: PublicWorldService,
    private val analyses: InitialWorldAnalysisService,
    private val applications: InitialWorldApplicationService,
    private val links: WorkLinkClient,
    private val events: EventClient,
) {
    @McpTool(
        name = "world_studio_list",
        description = "내 세계관(WorldStudio) 요약 목록을 조회한다(GET /api/v1/world-studios). 관계 저장소 전환 전·미완료 상태도 relationshipStatus로 알려 주고, 연결된 소설이 있으면 linkedWorkId를 채운다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun list(context: McpTransportContext): List<WorldStudioSummaryResponse> = worldTool {
        val rows = studio.list(context.callerUuid())
        // AI가 목록으로 '이 소설의 세계관'을 찾으므로, 연결을 모르면 '연결 없음'으로 답하지 않고 실패한다.
        val linked = linkedWorkIds(rows.map { it.worldId }) ?: throw McpToolFailure(502, null, "연결된 소설을 확인하지 못했어요.")
        rows.map { it.copy(linkedWorkId = linked[it.worldId]) }
    }

    @McpTool(
        name = "world_studio_create",
        description = "새 세계관을 만든다(POST /api/v1/world-studios). id를 생략하면 새로 만들고 재시도에는 같은 id·같은 입력을 다시 보내면 중복 없이 같은 세계관을 돌려주며, 입력 오류는 422·같은 id에 다른 입력은 409다. 응답의 draftRevision(0)이 첫 저장(world_studio_edit_draft)의 expectedDraftRevision이다.",
    )
    fun create(
        context: McpTransportContext,
        @McpToolParam(description = "생성 입력: name(필수, 1~100자)·description(선택, 20,000자 이하)·id(선택, 재시도 식별용 UUID)") request: CreateWorldRequest,
    ): WorldDraftResponse = worldTool { linked(studio.create(context.callerUuid(), request)).also { changed(context, "${it.worldId}") } }

    @McpTool(
        name = "world_studio_read",
        description = "세계관의 현재 초안(카드·관계·공개 설정)을 조회한다(GET /api/v1/world-studios/{id}). 관계는 episode(선택)화 시점의 것이며 생략하면 최신 회차다. relationshipEpisodes는 관계 id마다 그 시점 관계가 시작된 회차('N화부터')다. 소유자만 가능하며 남의 세계관은 404, episode 값 오류는 422, 관계 저장소 전환 필요·불일치는 409, 관계 저장 미완료는 503이다. 카드에는 삭제한 것(lifecycle=removed)도 들어 있다(지난 회차 관계의 끝점일 수 있다). draftRevision이 다음 저장의 expectedDraftRevision이고 카드·관계 semanticMetadata의 키 뜻은 world_studio_edit_draft의 request 설명을 본다. 관계 source → target 「label」은 'target은 source의 label'로 읽는다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun read(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = "관계를 볼 회차 순번(연결된 소설의 회차, 1 이상의 정수). 생략하면 최신 회차", required = false) episode: String?,
    ): WorldDraftResponse = worldTool { linked(studio.draft(uuidArg(id), context.callerUuid(), episodeFromText(episode))) }

    @McpTool(
        name = "world_studio_edit_draft",
        description = "세계관 초안(이름·설명·카드·관계)을 저장한다(PUT /api/v1/world-studios/{id}/draft). 카드·관계는 부분 수정이 아니라 통째로 덮어쓴다: 고칠 항목은 world_studio_read로 읽은 전체에서 바꿀 필드만 고쳐 보내고(semanticMetadata는 허용 키만 그대로 두고 허용하지 않는 옛 키는 뺀다), 빠뜨린 선택 필드는 기본값(분류 비움·별칭과 태그 없음·비공개·semanticMetadata 빈 객체, 관계는 direction·polarity null·label·body 빈 글)으로 바뀐다. name·description도 바꾸지 않을 때는 읽은 값을 다시 보내야 하고 보낸 값으로 덮어쓴다. 기본(replace=false)은 보낸 카드·관계만 추가·갱신한다. replace=true는 보낸 것이 전부라는 뜻이라 보내지 않은 카드는 삭제되고 보내지 않은 관계는 그 회차에서 끝나니 일부만 고칠 때는 쓰지 않는다. 관계는 episode(선택)화 시점의 것이며 생략하면 최신 회차다. 관계마다 다른 회차에 기록하려면 relationshipEpisodes(관계 id → 'N화부터')를 준다. 설정 삭제(lifecycle=removed·replace=true에서 생략)는 episode를 생략한 최신 회차에서만 하며 지정하면 422다. 소유자만 가능하며 expectedDraftRevision(world_studio_read 또는 직전 저장 응답의 draftRevision, 저장에 성공하면 1 늘어난다)이 어긋나면 409이고, 결과를 못 받으면 같은 key·같은 입력으로 재시도한다. 입력 오류는 422이며 semanticMetadata의 허용 키·형식을 어기면 detail에 카드·관계 id와 키 이름이 나온다(허용 키는 request 설명을 본다).",
    )
    fun editDraft(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = EDIT_DRAFT_INPUT) request: EditWorldDraftRequest,
    ): WorldDraftResponse = worldTool { linked(studio.edit(uuidArg(id), context.callerUuid(), request)).also { changed(context, id) } }

    @McpTool(
        name = "world_studio_save_revision",
        description = "세계관 초안의 카드·설정을 불변 버전으로 확정한다(POST /api/v1/world-studios/{id}/revisions). 소유자만 가능하며 expectedDraftRevision이 어긋나면 409이고 같은 key·같은 입력의 재시도는 같은 버전을 돌려준다(관계의 과거 상태는 저장하지 않는다). 확정하면 draftRevision이 1 늘어나 다음 저장은 새 값을 읽어 써야 하고, 활성 카드 가운데 title 또는 body가 빈 것이 있으면 422다. 공개 세계관·독자 설정 위키·이어받기는 초안이 아니라 마지막 확정 버전의 카드를 보여 주므로 고친 내용을 독자에게 보이려면 확정해야 한다.",
    )
    fun saveRevision(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = "확정 입력: expectedDraftRevision(world_studio_read의 draftRevision)·key(1~200바이트, 재시도 식별용)") request: SaveWorldRequest,
    ): WorldRevisionResponse = worldTool { studio.save(uuidArg(id), context.callerUuid(), request).also { changed(context, id) }.forAi() }

    @McpTool(
        name = "world_studio_update_publication",
        description = "세계관의 공개 범위(private|public)와 장르를 바꾼다(PUT /api/v1/world-studios/{id}/publication). 소유자만 가능하며 확정한 버전이 없으면 설정만 되고 listed=false이고, 남의 세계관은 404·값 오류는 422다. 공개해도 연결된 소설이 있는 세계관에서는 작가 전용 카드(revealFromEpisode가 없고 visibility도 private)가 독자에게 보이지 않지만, 연결된 소설이 없는 동안은 지우지 않은 카드가 모두 공개된다.",
    )
    fun updatePublication(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = "공개 입력: visibility(private|public)·genre(Content 장르 코드 genre-NN, 선택. 활성 장르만 새로 고를 수 있고 이미 붙은 장르는 그대로 두면 통과)") request: PublicationRequest,
    ): PublicationResponse = worldTool { studio.publication(uuidArg(id), context.callerUuid(), request).also { changed(context, id) } }

    @McpTool(
        name = "world_studio_revisions",
        description = "세계관의 확정 버전 목록(버전 ID·번호·저장 시각)을 최신순으로 조회한다(GET /api/v1/world-studios/{id}/revisions). 소유자만 가능하다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun revisions(context: McpTransportContext, @McpToolParam(description = "세계관 ID(UUID)") id: String): List<WorldRevisionSummaryResponse> = worldTool { studio.revisionSummaries(uuidArg(id), context.callerUuid()) }

    @McpTool(
        name = "world_studio_revision_read",
        description = "확정된 세계관 버전 하나의 카드·설정을 조회한다(GET /api/v1/world-studios/{id}/revisions/{revisionId}). 소유자만 가능하며 현재 관계를 과거 관계로 섞지 않고 없는 버전은 404다. 확정 버전으로 초안을 되돌리는 도구는 없다(화면 전용).",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun revisionRead(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = "확정 버전 ID(UUID)") revisionId: String,
    ): WorldRevisionResponse = worldTool { studio.revision(uuidArg(id), context.callerUuid(), uuidArg(revisionId)).forAi() }

    @McpTool(
        name = "world_studio_public_list",
        description = "공개 세계관 목록을 최근 공개순으로 조회한다(GET /api/v1/public/world-studios). 인증이 필요 없고 genre(코드)·page(0부터)·size(1~100, 기본 24)는 선택이며 값 오류는 422다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun publicList(
        @McpToolParam(description = "장르 코드(Content 장르 코드 genre-NN, 목록은 GET /api/v1/public/genres의 code). 생략하면 전체", required = false) genre: String?,
        @McpToolParam(description = "쪽 번호(0부터)", required = false) page: String?,
        @McpToolParam(description = "쪽 크기(1~100, 기본 24)", required = false) size: String?,
    ): PublicWorldPageResponse = worldTool { publicWorlds.list(genre, null, page, size) }

    @McpTool(
        name = "world_studio_public_card_search",
        description = "공개 세계관의 보이는 카드 중 제목·별칭·태그(본문 제외)에 q가 들어 있는 카드를 조회한다(GET /api/v1/public/world-studios/cards와 같은 결과). 인증이 필요 없고 q 없음·값 오류는 422다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun publicCardSearch(
        @McpToolParam(description = "카드 제목·별칭·태그 검색어. 없거나 공백이면 422", required = false) q: String?,
        @McpToolParam(description = "쪽 번호(0부터)", required = false) page: String?,
        @McpToolParam(description = "쪽 크기(1~100, 기본 24)", required = false) size: String?,
    ): PublicWorldCardSearchResponse = worldTool { publicWorlds.cards(q, page, size) }

    @McpTool(
        name = "world_studio_public_read",
        description = "공개 세계관 하나를 조회한다(GET /api/v1/public/world-studios/{id}). 인증이 필요 없고 마지막 확정 버전에서 연결된 소설이 없으면 지우지 않은 카드 모두를, 연결됐으면 기준 회차(연결된 공개 소설의 발행된 마지막 회차) 이하로 공개된 카드를 보이는 카드로 하고, 그 카드끼리의 그 시점(연결이 없으면 최신) 관계(관계마다 기준 회차까지의 변화 history 포함)만 돌려주며 비공개·확정 버전 없음·없는 세계관은 404다. cardIds를 주면 보이는 카드 중 해당 ID와 그 카드끼리의 관계만 남긴다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun publicRead(
        @McpToolParam(description = "세계관 ID(UUID)") id: String,
        @McpToolParam(description = "카드 UUID 1~50개를 쉼표로 연결. 생략하면 전체", required = false) cardIds: String?,
    ): PublicWorldResponse = worldTool {
        val ids = cardIds?.let { value ->
            val parts = value.split(",")
            if (parts.size !in 1..50) throw ContentFailure(422, "cardIds 값을 확인해 주세요.")
            parts.map { part ->
                val text = part.trim()
                val id = try { UUID.fromString(text) } catch (_: IllegalArgumentException) { throw ContentFailure(422, "cardIds 값을 확인해 주세요.") }
                if (!id.toString().equals(text, ignoreCase = true)) throw ContentFailure(422, "cardIds 값을 확인해 주세요.")
                id
            }.toSet()
        }
        val world = publicWorlds.detail(uuidArg(id)).forAi()
        if (ids == null) world else {
            // ponytail: 내부는 세계관 전체를 읽고 응답만 줄인다. 더 커지면 서비스 쿼리로 옮긴다.
            val cards = world.cards.filter { it.id in ids }
            val shown = cards.map { it.id }.toSet()
            world.copy(cards = cards, relationships = world.relationships.filter { it.sourceCardId in shown && it.targetCardId in shown })
        }
    }

    @McpTool(
        name = "world_analysis_create",
        description = "세계관 초안 원문을 AI로 분석해 설정 후보를 만든다(POST /api/v1/world-studios/{worldId}/analyses). 소유자만 가능하고 같은 key는 저장된 결과를 돌려주며(executionStatus가 running이면 world_analysis_read로 확인), 분석 실패(502)·결과 미확인(503)은 도구 오류이니 같은 key로 다시 실행하지 않는다.",
    )
    fun createAnalysis(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 입력: key(영숫자·:_- 1~200자, 재시도 식별용)·expectedDraftRevision(world_studio_read의 draftRevision)") request: InitialWorldAnalysisRequest,
    ): InitialWorldAnalysisResponse = worldTool {
        val read = analyses.analyze(uuidArg(worldId), context.callerUuid(), request)
        val body = read.body
        // REST는 failed를 502, unknown을 503으로 답한다. 본문만 돌려주면 실패가 성공처럼 보이므로 같은 상태의 도구 오류로 낸다.
        val status = when (body.executionStatus) {
            "failed" -> 502
            "unknown" -> 503
            else -> return@worldTool body
        }
        throw McpToolFailure(status, read.failureCode,
            "분석을 끝내지 못했어요(실행 상태 ${body.executionStatus}, 분석 ID ${body.analysisId}). 같은 key로 다시 실행하지 말고 world_analysis_read로 확인해 주세요.")
    }

    @McpTool(
        name = "world_analysis_list",
        description = "세계관의 분석 목록을 최신순으로 조회한다(GET /api/v1/world-studios/{worldId}/analyses). 소유자만 가능하다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun listAnalyses(context: McpTransportContext, @McpToolParam(description = "세계관 ID(UUID)") worldId: String): List<InitialWorldAnalysisResponse> = worldTool { analyses.list(uuidArg(worldId), context.callerUuid()) }

    @McpTool(
        name = "world_analysis_read",
        description = "분석 하나를 조회한다(GET /api/v1/world-studios/{worldId}/analyses/{analysisId}). 소유자만 가능하고 executionStatus(running|completed|failed|unknown)가 성공 여부를, freshness가 stale이면 그 뒤 초안이 바뀌었음을 나타낸다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun readAnalysis(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 ID(UUID)") analysisId: String,
    ): InitialWorldAnalysisResponse = worldTool { analyses.get(uuidArg(worldId), context.callerUuid(), uuidArg(analysisId)).body }

    @McpTool(
        name = "world_analysis_candidates",
        description = "분석이 만든 설정 후보 목록을 조회한다(GET /api/v1/world-studios/{worldId}/analyses/{analysisId}/candidates). 소유자만 가능하며 완료 전이거나 실패한 분석은 빈 목록이다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun analysisCandidates(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 ID(UUID)") analysisId: String,
    ): List<InitialWorldStoredCandidate> = worldTool { analyses.candidates(uuidArg(worldId), context.callerUuid(), uuidArg(analysisId)) }

    @McpTool(
        name = "world_analysis_decide",
        description = "분석 후보 하나의 검토 결정(approve|edit|hold|reject)을 기록한다(POST /api/v1/world-studios/{worldId}/analyses/{analysisId}/candidates/{candidateId}/decisions). 소유자만 가능하고 초안 반영·확정 저장은 하지 않으며, 같은 key의 재시도는 저장된 결정을 돌려주고 결정 순서가 어긋나거나 분석이 오래됐으면 409다.",
    )
    fun decide(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 ID(UUID)") analysisId: String,
        @McpToolParam(description = "후보 ID(UUID, world_analysis_candidates의 candidateId)") candidateId: String,
        @McpToolParam(description = "결정 입력: key(재시도 식별용)·expectedDecisionSequence(이 후보의 마지막 결정 번호, 처음이면 0)·action(approve|edit|hold|reject)·editedCandidate(action이 edit일 때만 후보 전체, 아니면 null이되 키는 생략하지 말 것)·comment") request: InitialWorldDecisionRequest,
    ): InitialWorldDecisionRecord = worldTool {
        analyses.decide(uuidArg(worldId), context.callerUuid(), uuidArg(analysisId), uuidArg(candidateId), request)
    }

    @McpTool(
        name = "world_analysis_apply",
        description = "승인한 분석 후보를 세계관 초안에 추가한다(POST /api/v1/world-studios/{worldId}/analyses/{analysisId}/applications). 소유자만 가능하고 같은 key·같은 입력은 저장된 요청을 이어서 처리하며, 반영하지 못했거나 결과를 확인하지 못하면(503) 도구 오류이니 world_analysis_application_read로 확인한다. 반영된 카드·관계에는 semanticMetadata.preprocessing(분석 출처)이 붙으니 이후 world_studio_edit_draft로 그 카드를 고칠 때 이 값을 그대로 돌려보낸다.",
    )
    fun applyAnalysis(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 ID(UUID)") analysisId: String,
        @McpToolParam(description = "반영 입력: key(재시도 식별용)·expectedDraftRevision(분석 때의 draftRevision)·candidates(승인한 후보의 candidateId와 마지막 decisionSequence 목록)") request: InitialWorldApplicationRequest,
    ): InitialWorldApplicationResponse = worldTool {
        val receipt = applications.apply(uuidArg(worldId), context.callerUuid(), uuidArg(analysisId), request)
        // REST는 applied를 200, applying을 202로 답하고 POST의 그 밖 상태(failed·unknown)는 503이다. 실패를 성공처럼 보이지 않게 같은 상태의 도구 오류로 낸다.
        if (receipt.status != "applied" && receipt.status != "applying") throw McpToolFailure(503, null,
            "반영을 끝내지 못했어요(상태 ${receipt.status}, 반영 ID ${receipt.applicationId}). world_analysis_application_read로 확인하거나 같은 요청으로 다시 호출해 주세요.")
        receipt.also { changed(context, worldId) }
    }

    @McpTool(
        name = "world_analysis_application_read",
        description = "분석 후보 반영 기록(receipt)을 조회한다(GET /api/v1/world-studios/{worldId}/analyses/{analysisId}/applications/{applicationId}). 소유자만 가능하며 저장을 다시 실행하지 않는다.",
        annotations = McpTool.McpAnnotations(readOnlyHint = true),
    )
    fun readApplication(
        context: McpTransportContext,
        @McpToolParam(description = "세계관 ID(UUID)") worldId: String,
        @McpToolParam(description = "분석 ID(UUID)") analysisId: String,
        @McpToolParam(description = "반영 ID(UUID)") applicationId: String,
    ): InitialWorldApplicationResponse = worldTool {
        applications.get(uuidArg(worldId), context.callerUuid(), uuidArg(analysisId), uuidArg(applicationId))
    }

    /**
     * REST와 같은 응답이다: 연결된 소설(1:1)은 Content가 정본이라 저장 뒤 World 트랜잭션 밖에서 따로 읽어 붙인다.
     * 읽지 못해도 도구는 성공하고 `linkedWorkUnavailable`로 알린다.
     * 카드 유형은 AI가 아는 기본 8종으로 준다([forAi]). AI가 그 카드를 다시 저장하면 `other`로 저장된다(한계).
     */
    private fun linked(draft: WorldDraftResponse): WorldDraftResponse {
        val found = linkedWorkIds(listOf(draft.worldId))
        return draft.forAi().copy(linkedWorkId = found?.get(draft.worldId), linkedWorkUnavailable = true.takeIf { found == null })
    }

    /** 읽지 못하면 null이고 예외 종류만 로그에 남긴다. */
    private fun linkedWorkIds(worldIds: List<UUID>): Map<UUID, String>? = try {
        // GET 쿼리로 보내므로 Content의 요청 헤더 한도(8KB)를 넘지 않게 나눠 읽는다.
        worldIds.chunked(100).fold(emptyMap()) { found, ids -> found + links.linkedWorkIds(ids) }
    } catch (e: Exception) {
        log.error("MCP 연결 소설 조회 실패: {}", e.javaClass.name)
        null
    }

    /**
     * 쓰기가 성공한 뒤 Content outbox에 `content.mcp.world-changed`를 한 번 남긴다(Content `McpChangeNotice`와 같은 사건, 수신자는 호출자).
     * 저장은 이미 끝났으므로 실패해도 도구를 실패시키지 않고 종류만 로그에 남기며 다시 보내지 않는다.
     * ponytail: 업무 트랜잭션 밖의 HTTP 한 번이라 그 사이 장애나 Content 중단이면 알림이 빠진다. 업그레이드는 World Service 트랜잭션 안의 outbox다.
     */
    private fun changed(context: McpTransportContext, worldId: String) {
        try {
            events.save(ContentEventRequest(null, "content.mcp.world-changed", "${context.callerUuid()}", "world", worldId))
        } catch (e: Exception) {
            log.error("MCP 변경 알림 기록 실패(변경은 이미 반영됨): target=world:{} cause={}", worldId, e.javaClass.name)
        }
    }
}

/** AI가 아는 카드 유형은 기본 8종뿐이라 운영 카테고리 코드는 `other`로, 원고 구축의 memoryReviews는 빼고 내보낸다(Content MCP와 같다). */
private fun CardPayload.forAi() = withMemoryReviews().copy(cardType = aiCardType(cardType))
private fun WorldDraftResponse.forAi() = copy(cards = cards.map { it.forAi() })
private fun WorldRevisionResponse.forAi() = copy(cards = cards.map { it.copy(card = it.card.forAi()) })
private fun PublicWorldResponse.forAi() = copy(cards = cards.map { it.copy(cardType = aiCardType(it.cardType)) })

// REST의 `@PathVariable UUID`는 형식이 틀리면 400이다.
private fun uuidArg(value: String): UUID =
    try { UUID.fromString(value) } catch (_: IllegalArgumentException) { throw McpToolFailure(400, null, "요청 형식과 필수 항목을 확인해 주세요.") }

// world_studio_edit_draft의 request 설명이다. 도구 설명은 동작·함정을, 이 필드 사전은 입력 칸의 규칙을 싣는다. semanticMetadata 허용 키는 아래 문장과 WorldStudioMcpToolsTest가 같이 고정한다.
private const val EDIT_DRAFT_INPUT =
    "초안 입력: expectedDraftRevision(world_studio_read 또는 직전 저장 응답의 draftRevision)·name(1~100자)·description(20,000자 이하)·" +
        "key(필수, 1~200바이트, 요청마다 새 값(UUID 권장). 결과를 못 받았을 때만 같은 key·같은 입력으로 다시 보내며 같은 key·같은 expectedDraftRevision에 다른 입력은 409)·" +
        "replace(false면 보낸 카드·관계만 추가·갱신, true면 보내지 않은 카드는 삭제하고 보내지 않은 관계는 그 회차에서 끝냄)·" +
        "cards(한 요청에 최대 1000개, 세계관 전체 활성 카드 10,000개까지. id는 새 카드면 호출자가 만든 UUID. title 200자·body 3,000자·classification 50자 이하, aliases·tags는 각 100개 이하(항목당 200자). " +
        "cardType=character|location|organization|ability|object|rule|event|other, areaCode=basic|space|history|society|culture|special|conflict, lifecycle=active|removed, " +
        "visibility=private|public(독자 공개는 revealFromEpisode로 정하고, visibility=public이면서 revealFromEpisode가 없으면 1화부터 공개로 읽는 옛 방식). " +
        "확정 저장(world_studio_save_revision)하려면 활성 카드의 title·body가 비어 있으면 안 됨. " +
        "카드 본문에서 다른 카드를 가리킬 때는 [보이는 글자](card:<카드 UUID>)로 쓰며(글자는 1~200자, 대괄호·줄바꿈 없음) 독자에게 아직 공개되지 않은 카드를 가리키는 링크는 공개 응답에서 글자만 남음)·" +
        "relationships(한 요청에 최대 1000개, 세계관 전체 활성 관계 10,000개까지. id는 새 관계면 호출자가 만든 UUID. label 200자·body 3,000자 이하. sourceCardId·targetCardId는 이 세계관의 서로 다른 카드이며 둘 다 필요(삭제하는 관계는 비워도 됨). " +
        "category=structural|emotional|identity, direction=directed|symmetric, polarity=asserted|denied('그 관계가 아니다'라는 기록). " +
        "관계 source → target 「label」은 'target은 source의 label'로 읽는다(예: source=홍길동, target=홍 판서, label=아버지 → 홍 판서는 홍길동의 아버지). label은 명사형 관계명으로 쓰고 서로 같은 관계(친구·형제)는 direction=symmetric으로 한 번만 쓴다. " +
        "body는 독자에게 보이는 관계 설명이므로 비밀은 쓰지 않고 인물의 characterDocs.episodes에 쓴다. " +
        "identity는 「동일 인물」로 sourceCardId=다른 이름 인물 카드·targetCardId=본체 인물 카드·direction=directed이고 episode 또는 그 관계의 relationshipEpisodes 값이 필요하며(끝내는 identity는 episode) 사슬·순환·한 카드에 본체 둘은 422)·" +
        "episode(선택, 연결된 소설의 회차 순번 1 이상. relationships는 그 회차 시점의 관계이며 바뀐 것만 그 회차에 기록하고 생략하면 최신 회차)·" +
        "relationshipEpisodes(선택, 관계 id → 그 관계의 'N화부터' 1 이상의 정수 JSON 값. 이 요청에서 삭제하지 않는 관계에만 줄 수 있고 모르는 id·삭제 관계·1 미만이거나 정수가 아닌 값(소수·문자열)은 422이며, 준 관계는 episode가 아니라 그 회차에 기록하고 안 준 관계와 삭제는 episode를 따른다)·" +
        "semanticMetadata(카드·관계, 선택, 기본 {})의 최상위 키는 아래만 허용하고 다른 키나 모양이 틀린 값은 422다(detail에 카드/관계 id와 키 이름이 나온다). " +
        "카드: revealFromEpisode(1 이상의 정수. 연결된 소설의 그 회차부터 독자에게 공개, 없으면 작가 전용. 연결된 소설이 없는 동안은 이 값과 무관하게 모두 공개이고 저장된 값은 그대로 두며 소설을 연결하면 다시 쓰인다)·" +
        "characterDocs(cardType=character만. soul·goal·episodes 세 키뿐이며 soul·goal은 문자열, episodes는 \"0\"(이야기 시작 전)·\"1\"… 회차 번호 문자열 → 그 회차의 기억 글. 문서마다 3,000자 이하. 인물의 IDENTITY는 카드 body이고 옛 memory 키는 episodes의 \"0\"으로 옮겨 보낸다)·" +
        "imageId(이 세계관에 올린 카드 이미지의 UUID, null이면 이미지 없음)·importedFrom(가져온 출처 {worldId, worldName, authorNickname, revisionNo, cardId}). " +
        "카드·관계의 studio·preprocessing·manuscriptBuild와 관계의 evidence는 화면·분석·원고 구축·템플릿이 쓰는 값이다: 새 카드·관계에는 넣지 말고, 기존 것을 고칠 때는 world_studio_read로 읽은 값을 고치지 말고 그대로 돌려보낸다(빼면 화면의 시간 표기·순서·관계 종류와 원고 구축의 출처·확인 필요 표시가 지워진다). 관계의 허용 키는 studio·preprocessing·manuscriptBuild·evidence뿐이다. " +
        "읽은 semanticMetadata에 허용하지 않는 키나 모양이 틀린 값(예: 임의로 넣은 키, 옛 characterDocs.memory)이 있어도 읽은 그대로 다시 보내면 저장돼 있던 값이라 통과하지만, 그 키의 값을 바꾸거나 새 키를 더하면 422이니(카드/관계 id와 키 이름을 알려 준다) 고칠 때는 그 키를 빼고 보낸다."
