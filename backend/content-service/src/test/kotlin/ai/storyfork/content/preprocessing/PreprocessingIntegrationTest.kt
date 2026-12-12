package ai.storyfork.content.preprocessing

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.auth.service.CoreCreditService
import ai.storyfork.content.auth.service.CoreNicknameService
import ai.storyfork.content.fixture.ContentTestConfig
import ai.storyfork.content.fixture.ContentTestDriver
import ai.storyfork.content.fixture.DraftRequest
import ai.storyfork.content.fixture.PublishRequest
import ai.storyfork.content.preprocessing.client.PreprocessingAiClient
import ai.storyfork.content.preprocessing.client.dto.PreprocessingAiRequest
import ai.storyfork.content.preprocessing.service.PreprocessingService
import ai.storyfork.content.preprocessing.service.dto.PreprocessingProgressRequest
import ai.storyfork.content.work.service.WorkService
import ai.storyfork.content.work.service.dto.CreateWorkRequest
import ai.storyfork.content.world.service.ManuscriptBuildSnapshot
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.blocks
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import ai.storyfork.content.worldclient.ManuscriptBuildClient
import ai.storyfork.content.worldclient.PrepJobPage
import ai.storyfork.content.worldclient.WorldPrepStatus
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.`when`
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * 전처리 오케스트레이션(#343)을 실제 PostgreSQL과 토큰 체인으로 검증한다.
 * 원고 구축 claim/failed는 world-service 포트라 [build] 대역으로 대체한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "app.manuscript-build.enabled=true",
    "DATABASE_URL=\${TEST_CONTENT_DATABASE_URL}", "DATABASE_USER=content_test", "DATABASE_PASSWORD=",
    "CONTENT_CORE_AUTH_TOKEN=content-test-service-credential-at-least-32",
    "OPERATIONS_SERVICE_TOKEN=operations-test-service-token-at-least-32",
    "INTERNAL_TOKEN=internal-test-service-token-at-least-32",
    "WORLD_SERVICE_BASE_URL=http://127.0.0.1:9",
    "CONTENT_WORLD_SERVICE_TOKEN=content-world-test-service-token-32chars",
])
@Import(ContentTestConfig::class)
@EnabledIfEnvironmentVariable(named = "TEST_CONTENT_DATABASE_URL", matches = ".+")
class PreprocessingIntegrationTest {
    @LocalServerPort var port = 0
    @MockitoBean lateinit var nicknames: CoreNicknameService
    @MockitoBean lateinit var ai: PreprocessingAiClient
    @MockitoBean lateinit var credits: CoreCreditService
    @MockitoBean lateinit var build: ManuscriptBuildClient
    @Autowired lateinit var works: WorkService
    @Autowired lateinit var driver: ContentTestDriver
    @Autowired lateinit var snapshot: ManuscriptBuildSnapshot
    @Autowired lateinit var service: PreprocessingService
    @Autowired @Qualifier("contentDataSource") lateinit var source: DataSource
    @Autowired lateinit var json: JsonMapper
    private val jdbc get() = JdbcTemplate(source)
    private val client = HttpClient.newHttpClient()
    private val operations = mapOf("X-Operations-Service-Token" to "operations-test-service-token-at-least-32")
    private val internal = mapOf("X-Internal-Token" to "internal-test-service-token-at-least-32")
    private val tag = UUID.randomUUID().toString().take(8)
    /** World prep-snapshot이 있는 작업 id. progress는 스냅샷 없을 때만, retry는 있을 때만 통과한다. */
    private val snapshots = ConcurrentHashMap.newKeySet<String>()
    @BeforeEach fun stubCredits() {
        `when`(credits.reserve(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)).thenReturn("res")
        doNothing().`when`(credits).settle(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)
        doNothing().`when`(credits).release(anyString(), anyString())
    }

    @BeforeEach fun stubWorldPort() {
        snapshots.clear()
        `when`(build.requireEnabled()).thenAnswer { }
        `when`(build.worldPrep(anyString() ?: "", any(UUID::class.java) ?: UUID(0, 0)))
            .thenReturn(WorldPrepStatus(false, emptySet(), emptySet()))
        `when`(build.frozenVersions(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenAnswer { inv ->
            val id = inv.getArgument<String>(0)
            if (id in snapshots) listOf(ManuscriptBuildVersion(1, "v1")) else emptyList()
        }
        `when`(build.hasExpiredLease(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenReturn(false)
        `when`(build.requeueSnapshot(anyString() ?: "")).thenReturn(true)
        `when`(build.requestKeyExists(anyString() ?: "", anyString() ?: "")).thenReturn(false)
        `when`(build.requiresLoadReview(nullable(UUID::class.java), anyList() ?: emptyList())).thenReturn(false)
        `when`(build.prepJobIds(nullable(Collection::class.java) as Collection<String>?, anyInt(), anyInt())).thenAnswer { inv ->
            val statuses = inv.getArgument<Collection<String>?>(0)
            val page = inv.getArgument<Int>(1)
            val size = inv.getArgument<Int>(2)
            // World manuscript_build_job이 있는 id만 목록에 오른다 → snapshots에 넣은 작업만.
            val rows = jdbc.query("SELECT id, status FROM preprocessing_job ORDER BY created_at DESC, id ASC") { rs, _ ->
                rs.getString(1) to rs.getString(2)
            }.filter { it.first in snapshots }
            val filtered = if (statuses == null) rows
            else rows.filter { (it.second in statuses) || (it.second == "unknown" && "loading" in statuses) }
            val slice = filtered.drop(page * size).take(size).map { it.first }
            PrepJobPage(slice, filtered.size.toLong())
        }
        `when`(build.status(any(UUID::class.java) ?: UUID(0, 0), any(UUID::class.java) ?: UUID(0, 0))).thenAnswer { inv ->
            val id = inv.getArgument<UUID>(0)
            ManuscriptBuildResponse(id, id, "queued", 0, 1, null, null, emptyList(), 0, id.toString())
        }
    }

    private fun work(owner: String): String {
        val id = works.create(owner, CreateWorkRequest("전처리 ${tag}", "소개", "ORIGINAL", listOf("판타지"), emptyList(), true)).id
        driver.edit(id, owner, DraftRequest("1화", "본문", 0))
        return id
    }
    private fun call(method: String, path: String, headers: Map<String, String>, body: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).header("Accept", "application/json")
        headers.forEach { (name, value) -> request.header(name, value) }
        if (body != null) request.header("Content-Type", "application/json")
        val publisher = if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)
        return client.send(request.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString())
    }
    private fun node(response: HttpResponse<String>): JsonNode = json.readTree(response.body())
    private fun report(stage: String, done: Int, failed: String? = null): String = json.writeValueAsString(buildMap<String, Any> {
        put("stage", stage); put("done", done); put("total", 1); put("failedEpisodes", if (failed == null) emptyList<Int>() else listOf(1))
        if (failed != null) put("failed", failed)
    })
    private fun failure(block: () -> Unit) = assertThrows(ContentFailure::class.java, block)
    private fun markRunning(jobId: String) {
        jdbc.update("UPDATE preprocessing_job SET status='running', started_at=now() WHERE id=?", jobId)
    }

    @Test fun `접수·진행·실패·재실행이 integer 배열 칼럼과 유일 인덱스까지 이어진다`() {
        val owner = UUID.randomUUID().toString()
        val id = work(owner)
        assertEquals(listOf(1), jdbc.queryForList("SELECT sequence FROM episode WHERE work_id=?", Int::class.java, id).filterNotNull().sorted())

        val started = service.start(id, owner)
        assertEquals(listOf<Any?>("queued", 1, 0, null), listOf(started.status, started.total, started.done, started.startedAt))
        assertEquals(started.id, started.build?.requestKey, "요청 key 없이 접수하면 key는 작업 id다")
        verify(ai).accept(PreprocessingAiRequest(started.id, id, listOf(1), BigDecimal("100"), "res"))
        assertEquals("{}", jdbc.queryForObject("SELECT failed_episodes::text FROM preprocessing_job WHERE id=?", String::class.java, started.id))
        assertEquals(409, failure { service.start(id, owner) }.status, "진행 중인 작업이 있으면 새로 접수하지 않는다")

        // World prep-snapshot이 있으면 Content progress는 거절한다(실행 결과는 World 경로).
        snapshots += started.id
        assertEquals(409, failure { service.progress(started.id, PreprocessingProgressRequest("extracting", 0, 1, emptyList())) }.status)
        snapshots.remove(started.id)
        markRunning(started.id)
        assertEquals("running", service.latest(id, owner).status)
        val failedProgress = service.progress(started.id, PreprocessingProgressRequest("extracting", 0, 1, listOf(1), "EXTRACTION_FAILED"))
        assertEquals(listOf<Any?>("failed", listOf(1), "EXTRACTION_FAILED"), listOf(failedProgress.status, failedProgress.failedEpisodes, failedProgress.error))
        assertEquals("{1}", jdbc.queryForObject("SELECT failed_episodes::text FROM preprocessing_job WHERE id=?", String::class.java, started.id))
        assertEquals(409, failure { service.progress(started.id, PreprocessingProgressRequest("extracting", 1, 1, emptyList())) }.status, "끝난 작업은 진행을 받지 않는다")
        assertEquals(started.id, service.latest(id, owner).id)
        assertEquals(404, failure { service.latest(id, "someone-else") }.status)

        snapshots += started.id
        val retried = service.retry(started.id)
        assertEquals(listOf<Any?>("queued", null, null), listOf(retried.status, retried.error, retried.finishedAt))
        // retry도 회원 시작이므로 크레딧 예약·상한을 다시 싣는다.
        verify(ai, times(2)).accept(PreprocessingAiRequest(started.id, id, listOf(1), BigDecimal("100"), "res"))
        assertEquals(409, failure { service.retry(started.id) }.status, "대기 중인 작업은 다시 실행하지 않는다")
        assertEquals(listOf("queued"), service.list(null, "0", "100").items.filter { it.workId == id }.map { it.status })
    }

    @Test fun `작품당 진행 중·완료 작업은 하나뿐이고 실패한 작업 뒤에는 새로 접수한다`() {
        val owner = UUID.randomUUID().toString()
        val id = work(owner)
        val first = service.start(id, owner)
        markRunning(first.id)
        service.progress(first.id, PreprocessingProgressRequest("extracting", 0, 1, listOf(1), "EXTRACTION_FAILED"))
        val second = service.start(id, owner)
        assertNotEquals(first.id, second.id)
        assertEquals(second.id, service.latest(id, owner).id)
        assertEquals(409, failure { service.retry(first.id) }.status, "더 새로운 작업이 있으면 옛 작업은 다시 실행하지 않는다")
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM preprocessing_job WHERE work_id=? AND status IN ('queued','running','loading','completed')", Int::class.java, id))
    }

    @Test fun `저장 회차가 없는 작품은 422이고 AI에 접수하지 않는다`() {
        val owner = UUID.randomUUID().toString()
        val id = works.create(owner, CreateWorkRequest("전처리 빈 ${tag}", "소개", "ORIGINAL", listOf("판타지"), emptyList(), true)).id
        assertEquals(422, failure { service.start(id, owner) }.status)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM preprocessing_job WHERE work_id=?", Int::class.java, id))
    }

    @Test fun `같은 회차의 반영된 버전은 건너뛰고 교체 발행본만 고정한다`() {
        val owner = UUID.randomUUID().toString()
        val id = work(owner)
        val saved = driver.writing(id, owner, 1)
        val old = saved.versions.single().id
        val published = driver.publishEpisode(id, owner, 1, PublishRequest(saved.draft.revision, true, versionId = old))
        val reflected = setOf(ManuscriptBuildVersion(1, old))
        fun freeze(excluded: Set<ManuscriptBuildVersion>) = snapshot.readPublished(id) { n, v -> !excluded.blocks(n, v) }
        assertNull(freeze(reflected))

        val revised = driver.writeEpisode(id, owner, 1, DraftRequest("1화", "새 인물 등장", published.draft.revision), true)
        val current = revised.versions.last().id
        assertNotEquals(old, current)
        assertNull(freeze(reflected), "저장만 한 새 버전은 아직 발행되지 않았다")
        driver.publishEpisode(id, owner, 1, PublishRequest(revised.draft.revision, true, versionId = current))

        val input = checkNotNull(freeze(reflected)).episodes.single()
        assertEquals(listOf(1, current, "새 인물 등장"), listOf(input.number, input.versionId, input.body))
        assertNull(freeze(reflected + ManuscriptBuildVersion(1, current)))
    }

    @Test fun `진행 보고는 AI 토큰만 목록·재실행은 운영 토큰만 받는다`() {
        val owner = UUID.randomUUID().toString()
        val id = work(owner)
        val job = UUID.randomUUID().toString()
        jdbc.update("INSERT INTO preprocessing_job(id,work_id,member_id,status,total,created_at) VALUES (?,?,?,'queued',1,now())", job, id, owner)
        val progress = "/internal/v1/preprocessing-jobs/${job}/progress"

        for (wrong in listOf(emptyMap(), operations, mapOf("X-Internal-Token" to "wrong-service-token-wrong-service-token"))) {
            assertEquals(403, call("POST", progress, wrong, report("extracting", 0)).statusCode(), "${wrong.keys}")
        }
        markRunning(job)
        val ok = call("POST", progress, internal, report("extracting", 0))
        assertEquals(200, ok.statusCode(), ok.body())
        assertEquals(listOf("${job}", "running"), listOf(node(ok).path("id").asString(), node(ok).path("status").asString()))
        assertEquals(422, call("POST", progress, internal, json.writeValueAsString(mapOf("stage" to "nope", "done" to 0, "total" to 1, "failedEpisodes" to emptyList<Int>()))).statusCode())
        assertEquals(404, call("POST", "/internal/v1/preprocessing-jobs/none/progress", internal, report("extracting", 0)).statusCode())

        assertEquals(403, call("GET", "/internal/v1/preprocessing-jobs", internal).statusCode(), "AI 토큰으로 운영 목록을 읽을 수 없다")
        assertEquals(403, call("GET", "/internal/v1/preprocessing-jobs", emptyMap()).statusCode())
        fun listed(status: String): List<JsonNode> {
            val list = call("GET", "/internal/v1/preprocessing-jobs?status=$status&size=100", operations)
            assertEquals(200, list.statusCode(), list.body())
            return node(list).path("items").toList().filter { it.path("workId").asString() == id }
        }
        assertEquals(emptyList<JsonNode>(), listed("running"))
        assertEquals(422, call("GET", "/internal/v1/preprocessing-jobs?status=done", operations).statusCode())

        val failedReport = call("POST", progress, internal, report("extracting", 0, "전처리 로직 미구현"))
        assertEquals("failed", node(failedReport).path("status").asString())
        assertEquals(409, call("POST", progress, internal, report("extracting", 0)).statusCode())
        val retryPath = "/internal/v1/preprocessing-jobs/${job}/retry"
        assertEquals(403, call("POST", retryPath, internal).statusCode(), "AI 토큰으로 재실행할 수 없다")
        val missing = call("POST", retryPath, operations)
        assertEquals(409, missing.statusCode(), missing.body())
        assertTrue(missing.body().contains("PREPROCESSING_SNAPSHOT_MISSING"))
        val current = service.start(id, owner)
        markRunning(current.id)
        // 목록 출처는 World manuscript_build_job이라 prep 스냅샷 전에는 비어 있다.
        assertEquals(emptyList<JsonNode>(), listed("running"))
        service.progress(current.id, PreprocessingProgressRequest("extracting", 0, 1, listOf(1), "EXTRACTION_FAILED"))
        snapshots += current.id
        val currentRetry = "/internal/v1/preprocessing-jobs/${current.id}/retry"
        val retried = call("POST", currentRetry, operations)
        assertEquals(202, retried.statusCode(), retried.body())
        assertEquals("queued", node(retried).path("status").asString())
        assertEquals(409, call("POST", currentRetry, operations).statusCode())
    }
}
