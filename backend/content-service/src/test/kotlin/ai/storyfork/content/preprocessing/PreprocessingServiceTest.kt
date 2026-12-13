package ai.storyfork.content.preprocessing

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.auth.service.CoreCreditService
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.preprocessing.client.PreprocessingAiClient
import ai.storyfork.content.preprocessing.client.PreprocessingAiFailure
import ai.storyfork.content.preprocessing.client.dto.PreprocessingAiRequest
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus.COMPLETED
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus.FAILED
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus.LOADING
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus.QUEUED
import ai.storyfork.content.preprocessing.domain.PreprocessingStatus.RUNNING
import ai.storyfork.content.preprocessing.entity.PreprocessingJobEntity
import ai.storyfork.content.preprocessing.repository.PreprocessingJobRepository
import ai.storyfork.content.preprocessing.service.PreprocessingService
import ai.storyfork.content.preprocessing.service.dto.PreprocessingJobResponse
import ai.storyfork.content.preprocessing.service.dto.PreprocessingProgressRequest
import ai.storyfork.content.preprocessing.service.dto.PreprocessingUpdateResponse
import ai.storyfork.content.work.entity.WorkEntity
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.worldclient.ManuscriptBuildClient
import ai.storyfork.content.worldclient.PrepJobPage
import ai.storyfork.content.worldclient.PrepSnapshot
import ai.storyfork.content.worldclient.WorldPrepStatus
import ai.storyfork.content.preprocessing.ManuscriptBuildFinished
import ai.storyfork.content.world.service.ManuscriptBuildInput
import ai.storyfork.content.world.service.ManuscriptBuildSnapshot
import ai.storyfork.content.world.service.ManuscriptBuildSource
import ai.storyfork.content.world.service.ManuscriptBuildVersion
import ai.storyfork.content.world.service.blocks
import ai.storyfork.content.world.service.dto.ManuscriptBuildRequest
import ai.storyfork.content.world.service.dto.ManuscriptBuildResponse
import java.math.BigDecimal
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.jvm.functions.Function2
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.ArgumentMatchers.startsWith
import org.mockito.ArgumentMatchers.isNull
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.*
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/** 전처리 작업 접수·진행·재실행(#343, DEC-50 실행 계약)을 DB·AI 서비스 없이 검증한다. 저장소·AI 클라이언트는 대역이다. */
class PreprocessingServiceTest {
    private val world = UUID.randomUUID()
    private val t0 = Instant.parse("2026-11-19T00:00:00Z")
    private val t1 = t0.plusSeconds(60)
    private val works = mock(WorkRepository::class.java)
    private val episodes = mock(EpisodeRepository::class.java)
    private val jobs = mock(PreprocessingJobRepository::class.java)
    private val ai = mock(PreprocessingAiClient::class.java)
    private val manager = mock(PlatformTransactionManager::class.java)
    private val build = mock(ManuscriptBuildClient::class.java)
    private val snapshot = mock(ManuscriptBuildSnapshot::class.java)
    private val worlds = mock(WorkWorldService::class.java)
    private val credits = mock(CoreCreditService::class.java).also { `when`(it.reserve(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)).thenReturn("res") }
    private val service = PreprocessingService(works, episodes, jobs, ai, build, snapshot, worlds, credits, TransactionTemplate(manager))
    private val work = WorkEntity(id = "work", ownerId = "00000000-0000-0000-0000-000000000001", title = "메밀꽃 필 무렵", worldStudioId = world)
    private val newestFirst = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))

    /** saveAndFlush가 불린 시점의 (상태, 사유)다. 같은 객체를 다시 저장해도 저장 순서를 구분할 수 있다. */
    private val savedStates = mutableListOf<Pair<String, String?>>()
    private val placeholder = PreprocessingJobEntity()
    private fun anyJob(): PreprocessingJobEntity = any(PreprocessingJobEntity::class.java) ?: placeholder
    private fun anyRequest(): PreprocessingAiRequest = any(PreprocessingAiRequest::class.java) ?: PreprocessingAiRequest("", "", emptyList())
    private fun aiRequests() = mockingDetails(ai).invocations.filter { it.method.name == "accept" }.map { it.arguments[0] as PreprocessingAiRequest }
    private fun savedJobs() = mockingDetails(jobs).invocations.filter { it.method.name == "saveAndFlush" }.map { it.arguments[0] as PreprocessingJobEntity }
    private fun rejected(block: () -> Unit) = assertThrows(ContentFailure::class.java, block)
    private fun job(status: String, id: String = "job") = PreprocessingJobEntity(id = id, workId = "work", memberId = "00000000-0000-0000-0000-000000000001", status = status, total = 3)
    private fun failedJob(failedEpisodes: List<Int> = emptyList()) = job(FAILED).apply {
        done = 1; this.failedEpisodes = failedEpisodes; failedReason = "고정 사유"; startedAt = t0; finishedAt = t1
    }

    @BeforeEach fun stubs() {
        reset(build, snapshot, jobs, works, episodes, ai, worlds, credits)
        `when`(credits.reserve(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)).thenReturn("res")
        savedStates.clear()
        val sources = listOf(1, 2, 5).map { ManuscriptBuildSource(it,"e$it","v$it","title","body") }
        `when`(snapshot.read("work","00000000-0000-0000-0000-000000000001")).thenReturn(ManuscriptBuildInput(sources))
        `when`(build.requeueSnapshot("job")).thenReturn(true)
        `when`(build.frozenVersions(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenReturn(emptyList())
        `when`(build.hasExpiredLease(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenReturn(false)
        `when`(build.prepSnapshot(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenReturn(null)
        `when`(build.requestKeyExists(anyString() ?: "", anyString() ?: "")).thenReturn(false)
        doReturn(false).`when`(build).requiresLoadReview(nullable(UUID::class.java), anyList() ?: emptyList())
        doReturn(WorldPrepStatus(false, buildVersions(1, 2, 5), emptySet())).`when`(build).worldPrep(anyString() ?: "", eq(world) ?: world)
        @Suppress("UNCHECKED_CAST")
        doReturn(PrepJobPage(emptyList(), 0)).`when`(build).prepJobIds(any() as Collection<String>?, anyInt(), anyInt())
        `when`(manager.getTransaction(any())).thenAnswer { SimpleTransactionStatus() }
        `when`(works.findById("work")).thenReturn(Optional.of(work))
        `when`(works.lockAll(listOf("work"))).thenAnswer { works.findById("work").stream().toList() }
        `when`(episodes.savedNumbers("work")).thenReturn(listOf(1, 2, 5))
        `when`(jobs.saveAndFlush(anyJob())).thenAnswer { call ->
            (call.arguments[0] as PreprocessingJobEntity).also { savedStates += it.status to it.failedReason }
        }
        `when`(jobs.findById(anyString() ?: "")).thenReturn(Optional.empty())
    }

    /** progress·retry가 트랜잭션 밖에서 같은 행을 읽도록 lock stub과 함께 findById도 연결한다. */
    private fun lockJob(job: PreprocessingJobEntity) {
        `when`(jobs.lock(job.id)).thenReturn(job)
        `when`(jobs.findById(job.id)).thenReturn(Optional.of(job))
    }

    // ---- start ----

    @Test fun `start queues one job for the saved episodes and hands it to the AI service after the first save`() {
        val response = service.start("work", "00000000-0000-0000-0000-000000000001")

        val saved = savedJobs().single()
        assertEquals(listOf<Any?>("work", world, "00000000-0000-0000-0000-000000000001", QUEUED, 0, 3), listOf(saved.workId, saved.worldId, saved.memberId, saved.status, saved.done, saved.total))
        assertEquals(PreprocessingJobResponse(saved.id, "work", QUEUED, 0, 3, emptyList(), null, null, null), response)
        assertEquals(listOf(PreprocessingAiRequest(saved.id, "work", listOf(1, 2, 5), BigDecimal("100"), "res")), aiRequests())
        verify(credits).reserve(eq("00000000-0000-0000-0000-000000000001") ?: "", startsWith("world-preprocessing:") ?: "", eq(BigDecimal("100")) ?: BigDecimal.ONE)
        val order = inOrder(jobs, ai)
        order.verify(jobs).saveAndFlush(anyJob())
        order.verify(ai).accept(anyRequest())
        assertEquals(listOf<Pair<String, String?>>(QUEUED to null), savedStates, "AI가 받아 줬으면 작업 행은 AI 진행 보고 전까지 그대로 queued다")
    }

    @Test fun `only the owner of a live work can start and nothing is created otherwise`() {
        for (other in listOf(work.copyOwner("other"), work.copyDeleted())) {
            `when`(works.findById("work")).thenReturn(Optional.of(other))
            assertEquals(404, rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }.status)
        }
        `when`(works.findById("work")).thenReturn(Optional.empty())
        assertEquals(404, rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }.status)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    @Test fun `a work without a saved episode is 422 and nothing is created`() {
        `when`(episodes.savedNumbers("work")).thenReturn(emptyList())
        assertEquals(422, rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }.status)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    @Test fun `an open or completed latest job is 409 and a failed one allows a new job`() {
        for (status in listOf(QUEUED, RUNNING, LOADING, COMPLETED)) {
            `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(status, "old"))
            assertEquals(409, rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }.status, status)
        }
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)

        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failedJob())
        assertEquals(QUEUED, service.start("work", "00000000-0000-0000-0000-000000000001").status)
        assertEquals(1, aiRequests().size)
    }

    @Test fun `a delayed request key from an older job cannot create a third job`() {
        val previous = failedJob()
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(previous)
        `when`(build.requestKeyExists("work", "old-key")).thenReturn(true)
        val request = ManuscriptBuildRequest(world, "old-key", true)
        assertEquals(409, rejected { service.start("work", work.ownerId, request) }.status)
        assertEquals(FAILED, previous.status)
        assertTrue(savedJobs().isEmpty())
        verifyNoInteractions(ai)
    }

    @Test fun `losing the unique index race is 409 and the AI service is not called`() {
        doThrow(DataIntegrityViolationException("duplicate")).`when`(jobs).saveAndFlush(anyJob())
        assertEquals(409, rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }.status)
        verifyNoInteractions(ai)
    }

    @Test fun `a lost acceptance response keeps the claim and answers 502`() {
        doThrow(PreprocessingAiFailure("AI_UNAVAILABLE")).`when`(ai).accept(anyRequest())

        val failure = rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }

        assertEquals(502, failure.status)
        assertEquals(listOf<Pair<String, String?>>(QUEUED to null), savedStates)
        val order = inOrder(jobs, ai)
        order.verify(jobs).saveAndFlush(anyJob())
        order.verify(ai).accept(anyRequest())
        assertNull(savedJobs().first().finishedAt)
    }

    // ---- latest ----

    @Test fun `latest reads the newest job of the work for its owner only`() {
        val running = job(RUNNING, "j2").apply { done = 2; startedAt = t0 }
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(running)

        assertEquals(PreprocessingJobResponse("j2", "work", RUNNING, 2, 3, emptyList(), null, t0.toString(), null), service.latest("work", "00000000-0000-0000-0000-000000000001"))

        assertEquals(404, rejected { service.latest("work", "other") }.status)
        verify(jobs, times(1)).findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")
    }

    @Test fun `latest pull-refreshes an open job from prep-snapshot before answering`() {
        val running = job(RUNNING, "j2").apply { done = 0; startedAt = t0; worldId = world }
        lockJob(running)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(running)
        `when`(build.prepSnapshot("j2", "work", work.ownerId)).thenReturn(
            PrepSnapshot(listOf(ManuscriptBuildVersion(1, "v1")), "completed", false, 1, emptyList(), null),
        )

        val response = service.latest("work", work.ownerId)

        assertEquals(listOf<Any?>(COMPLETED, 1, t0.toString(), true), listOf(response.status, response.done, response.startedAt, response.finishedAt != null))
        verify(build).prepSnapshot("j2", "work", work.ownerId)
    }

    @Test fun `latest keeps stored values when prep-snapshot cannot be read`() {
        val running = job(RUNNING, "j2").apply { done = 2; startedAt = t0 }
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(running)
        `when`(build.prepSnapshot("j2", "work", work.ownerId)).thenThrow(ContentFailure(503, "world down"))

        assertEquals(PreprocessingJobResponse("j2", "work", RUNNING, 2, 3, emptyList(), null, t0.toString(), null),
            service.latest("work", work.ownerId))
        verify(jobs, never()).saveAndFlush(anyJob())
    }

    @Test fun `latest without any job is 404 with its own code`() {
        val failure = rejected { service.latest("work", "00000000-0000-0000-0000-000000000001") }
        assertEquals(404, failure.status)
        assertEquals("PREPROCESSING_NOT_STARTED", failure.code)
    }

    // ---- progress ----

    @Test fun `progress applies the report to the locked open job and answers its new state`() {
        val queued = job(QUEUED)
        lockJob(queued)

        val response = service.progress("job", PreprocessingProgressRequest("extracting", 1, 3, emptyList()))

        assertEquals(listOf<Any?>("job", RUNNING, 1, 3), listOf(response.id, response.status, response.done, response.total))
        assertNotNull(queued.startedAt)
        assertEquals(listOf<Pair<String, String?>>(RUNNING to null), savedStates)
    }

    @Test fun `progress with a failure reason fails the job and keeps the reported episodes`() {
        lockJob(job(RUNNING))

        val response = service.progress("job", PreprocessingProgressRequest("extracting", 1, 3, listOf(2), "전처리 로직 미구현"))

        assertEquals(listOf<Any?>(FAILED, "전처리 로직 미구현", listOf(2)), listOf(response.status, response.error, response.failedEpisodes))
        assertNotNull(response.finishedAt)
    }

    @Test fun `progress of an unknown job is 404 and of a finished job 409 without saving`() {
        `when`(jobs.findById("none")).thenReturn(Optional.empty())
        assertEquals(404, rejected { service.progress("none", PreprocessingProgressRequest("extracting", 0, 3, emptyList())) }.status)
        for (status in listOf(COMPLETED, FAILED)) {
            lockJob(job(status, "done"))
            assertEquals(409, rejected { service.progress("done", PreprocessingProgressRequest("extracting", 0, 3, emptyList())) }.status, status)
        }
        verify(jobs, never()).saveAndFlush(anyJob())
    }

    // ---- list ----

    @Test fun `list pages the jobs that have a V15 build row newest first and filters by status`() {
        val failed = failedJob(listOf(2))
        `when`(build.prepJobIds(isNull(), eq(0), eq(20))).thenReturn(PrepJobPage(listOf(failed.id), 41))
        `when`(build.prepJobIds(eq(listOf("failed")), eq(1), eq(50))).thenReturn(PrepJobPage(listOf(failed.id), 51))
        `when`(jobs.findAllById(listOf(failed.id))).thenReturn(listOf(failed))

        val all = service.list(null, null, null)
        assertEquals(41L, all.total)
        assertEquals(listOf(PreprocessingJobResponse("job", "work", FAILED, 1, 3, listOf(2), "고정 사유", t0.toString(), t1.toString())), all.items)
        assertEquals(51L, service.list("failed", "1", "50").total)
    }

    @Test fun `the loading filter reads the V15 unknown state too`() {
        val loading = job(LOADING)
        `when`(build.prepJobIds(eq(listOf("loading", "unknown")), eq(0), eq(20))).thenReturn(PrepJobPage(listOf(loading.id), 1))
        `when`(jobs.findAllById(listOf(loading.id))).thenReturn(listOf(loading))

        assertEquals(listOf(LOADING), service.list("loading", null, null).items.map { it.status })
    }

    @Test fun `list pull-refreshes only open rows one snapshot at a time`() {
        val open = job(RUNNING, "open").apply { done = 0 }
        val closed = failedJob()
        lockJob(open)
        `when`(build.prepJobIds(isNull(), eq(0), eq(20))).thenReturn(PrepJobPage(listOf(open.id, closed.id), 2))
        `when`(jobs.findAllById(listOf(open.id, closed.id))).thenReturn(listOf(open, closed))
        `when`(build.prepSnapshot("open", "work", work.ownerId)).thenReturn(
            PrepSnapshot(emptyList(), "running", false, 2, emptyList(), null),
        )

        val items = service.list(null, null, null).items
        assertEquals(listOf(2, 1), items.map { it.done })
        verify(build, times(1)).prepSnapshot("open", "work", work.ownerId)
        assertEquals(1, mockingDetails(build).invocations.count { it.method.name == "prepSnapshot" })
    }

    @Test fun `list rejects an unknown status and bad paging with 422`() {
        for ((status, page, size) in listOf(Triple("done", null, null), Triple("FAILED", null, null), Triple(null, "-1", null), Triple(null, "x", null), Triple(null, null, "0"), Triple(null, null, "101"))) {
            assertEquals(422, rejected { service.list(status, page, size) }.status, "${status} ${page} ${size}")
        }
        verifyNoInteractions(jobs)
    }

    @Test fun `restarted service quarantines a queued job with no snapshot on read retry and new admission`() {
        val orphan = job(QUEUED, UUID.randomUUID().toString())
        lockJob(orphan)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(orphan)
        val response = service.latest("work", work.ownerId)
        assertEquals(QUEUED, response.status)
        assertEquals("manual_review", response.recovery)
        assertNull(response.build)
        for (action in listOf<() -> Unit>({ service.retry(orphan.id) }, { service.start("work", work.ownerId) })) {
            val error = rejected(action)
            assertEquals(409, error.status)
            assertEquals("PREPROCESSING_SNAPSHOT_MISSING", error.code)
        }
        assertEquals(QUEUED, orphan.status)
        assertNull(orphan.finishedAt)
        assertTrue(savedJobs().isEmpty())
        verifyNoInteractions(ai)
    }

    @Test fun `legacy retry without an immutable input returns 409 and preserves the failed row`() {
        val old = failedJob(listOf(2))
        lockJob(old)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc(old.workId, "initial")).thenReturn(old)
        `when`(build.frozenVersions(old.id, old.workId, old.memberId)).thenReturn(emptyList())
        val error = rejected { service.retry(old.id) }
        assertEquals(409, error.status)
        assertEquals("PREPROCESSING_SNAPSHOT_MISSING", error.code)
        assertEquals(FAILED, old.status)
        assertEquals(t1, old.finishedAt)
        assertEquals(listOf(2), old.failedEpisodes)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    @Test fun `unconfirmed or partial load blocks a new request without changing the old job`() {
        val old = failedJob()
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(old)
        doReturn(true).`when`(build).requiresLoadReview(nullable(UUID::class.java), anyList() ?: emptyList())
        val error = rejected { service.start("work", "00000000-0000-0000-0000-000000000001") }
        assertEquals(409, error.status)
        assertEquals("PREPROCESSING_LOAD_REVIEW_REQUIRED", error.code)
        assertEquals(FAILED, old.status)
        assertEquals(t1, old.finishedAt)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    // ---- retry ----

    private fun initialFailed(id: String = UUID.randomUUID().toString(), failedEpisodes: List<Int> = emptyList()) =
        failedJob(failedEpisodes).apply { this.id = id }

    private fun stubPublishStatus(id: String) {
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId))).thenReturn(
            ManuscriptBuildResponse(UUID.fromString(id), world, "queued", 0, 3, null, null, emptyList(), 0, "publish:x"))
    }

    @Test fun `retry requeues the latest failed job and sends its failed episodes or else all saved ones`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val withFailures = initialFailed(id, listOf(2, 5))
        lockJob(withFailures)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(withFailures)
        stubPublishStatus(id)

        val response = service.retry(id)

        assertEquals(listOf<Any?>(QUEUED, null, null, null), listOf(response.status, response.error, response.startedAt, response.finishedAt))
        assertEquals(listOf(PreprocessingAiRequest(id, "work", listOf(2, 5))), aiRequests())
        assertEquals(listOf<Pair<String, String?>>(QUEUED to null), savedStates)

        val withoutFailures = initialFailed(id)
        lockJob(withoutFailures)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(withoutFailures)
        service.retry(id)
        assertEquals(listOf(1, 2, 5), aiRequests().last().episodes)
    }

    @Test fun `retry of an unknown job is 404 of a job that is not failed 409 and of an older job 409`() {
        assertEquals(404, rejected { service.retry("none") }.status)
        for (status in listOf(QUEUED, RUNNING, LOADING, COMPLETED)) {
            val row = job(status, UUID.randomUUID().toString())
            lockJob(row)
            `when`(build.frozenVersions(row.id, "work", ownerId)).thenReturn(listOf(1).map { ManuscriptBuildVersion(it, "v$it") })
            assertEquals(409, rejected { service.retry(row.id) }.status, status)
        }
        val old = initialFailed()
        lockJob(old)
        `when`(build.frozenVersions(old.id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(RUNNING, "newer"))
        assertEquals(409, rejected { service.retry(old.id) }.status, "더 새로운 작업이 있으면 옛 작업은 다시 실행하지 않는다")
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    @Test fun `an unconfirmed retry delivery keeps the same claim and answers 502`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = initialFailed(id, listOf(2))
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        stubPublishStatus(id)
        doThrow(PreprocessingAiFailure("AI_TIMEOUT")).`when`(ai).accept(anyRequest())

        assertEquals(502, rejected { service.retry(id) }.status)

        assertEquals(listOf<Pair<String, String?>>(QUEUED to null), savedStates)
        assertEquals(listOf(2), failed.failedEpisodes, "실패 회차 기록은 AI의 다음 보고 전까지 지우지 않는다")
    }

    @Test fun `retry that loses the unique index race is 409 and the AI service is not called`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = initialFailed(id)
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        doThrow(DataIntegrityViolationException("duplicate")).`when`(jobs).saveAndFlush(anyJob())

        assertEquals(409, rejected { service.retry(id) }.status)
        verify(build).requeueSnapshot(id)
        verifyNoInteractions(ai)
    }

    @Test fun `world requeue failure leaves content failed so retry can converge`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        val failed = initialFailed(id, listOf(2))
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        `when`(build.requeueSnapshot(id)).thenReturn(false)
        stubPublishStatus(id)

        assertEquals(409, rejected { service.retry(id) }.status)
        assertEquals(FAILED, failed.status)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)

        `when`(build.requeueSnapshot(id)).thenReturn(true)
        assertEquals(QUEUED, service.retry(id).status)
        assertEquals(listOf(PreprocessingAiRequest(id, "work", listOf(2))), aiRequests())
    }

    // ---- 입력 준비 실패 ----

    private fun anyUuid():UUID=any(UUID::class.java) ?: UUID(0,0)
    private fun anyBuildRequest():ManuscriptBuildRequest=any(ManuscriptBuildRequest::class.java) ?: ManuscriptBuildRequest(world,"key",true)
    private fun anyInput():ManuscriptBuildInput=any(ManuscriptBuildInput::class.java) ?: ManuscriptBuildInput(listOf(ManuscriptBuildSource(1,"e","v","title","body")))
    private fun prepareFails(error:Throwable) {
        doThrow(error).`when`(build).prepare(anyUuid(),anyString(),anyUuid(),anyBuildRequest(),anyInput())
        `when`(jobs.lock(anyString())).thenAnswer { savedJobs().last() }
    }

    @Test fun `a refused input preparation removes the intake row instead of locking the work`() {
        val reason=ContentFailure(409,"이미 설정이 있는 세계관에는 원고로 세계관을 만들 수 없어요.")
        prepareFails(reason)

        assertSame(reason,rejected { service.start("work","00000000-0000-0000-0000-000000000001") })

        val intake=savedJobs().single()
        verify(jobs).delete(intake)
        assertEquals(listOf<Pair<String,String?>>(QUEUED to null),savedStates,"접수가 성립하지 않았으니 실패 행을 남기지 않는다")
        verifyNoInteractions(ai)
    }

    @Test fun `a failure after the immutable input exists keeps the row as failed for review`() {
        `when`(build.frozenVersions(anyString() ?: "", anyString() ?: "", anyString() ?: "")).thenReturn(listOf(1,2,5).map { ManuscriptBuildVersion(it, "v$it") })
        prepareFails(IllegalStateException("late"))

        assertThrows(IllegalStateException::class.java) { service.start("work","00000000-0000-0000-0000-000000000001") }

        assertEquals(FAILED,savedJobs().last().status)
        verify(jobs,never()).delete(anyJob())
    }

    @Test fun `prepare failure still removes intake when world snapshot lookup fails`() {
        prepareFails(ContentFailure(409, "이미 설정이 있는 세계관에는 원고로 세계관을 만들 수 없어요."))
        `when`(build.frozenVersions(anyString() ?: "", anyString() ?: "", anyString() ?: ""))
            .thenThrow(ContentFailure(502, "World 연동에 실패했습니다."))

        assertThrows(ContentFailure::class.java) { service.start("work", ownerId) }

        val intake = savedJobs().single()
        verify(jobs).delete(intake)
        verifyNoInteractions(ai)
    }

    // ---- latest: 가장 최근 업데이트 작업을 최초 구축 필드 옆에 싣는다 ----

    private val ownerId = "00000000-0000-0000-0000-000000000001"
    private fun buildVersions(vararg numbers: Int) = numbers.map { ManuscriptBuildVersion(it, "v$it") }.toSet()

    @Test fun `a version present in both reflected and failed update sets still blocks a new update like the original union`() {
        // 원본: reflectedVersions + failedUpdateVersions 합집합. 실패 뒤 재시도로 완료돼도 반영 집합에 있으면 다시 고르지 않는다.
        val version = ManuscriptBuildVersion(3, "v3")
        val excluded = setOf(version) + setOf(version)
        assertTrue(excluded.blocks(3, "v3"))
        ready(reflected = setOf(version), failedUpdates = setOf(version))
        stubPublished(null, setOf(version))
        assertEquals("NO_NEW_EPISODES", service.startUpdate("work", ownerId, "v-next"))
    }
    private fun updateJob(status: String, episodes: List<Int> = listOf(6, 7)) = job(status, UUID.randomUUID().toString()).apply {
        kind = "update"; worldId = world
        `when`(build.frozenVersions(id, workId, memberId)).thenReturn(episodes.map { ManuscriptBuildVersion(it, "v$it") })
    }
    private fun buildResponse(job: PreprocessingJobEntity, status: String, failure: String?) =
        ManuscriptBuildResponse(UUID.fromString(job.id), world, status, 0, 2, null, failure, emptyList(), 0, "publish:v")

    @Test fun `latest also reports the newest update job and leaves the initial fields as they were`() {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(COMPLETED, "j1"))
        val update = updateJob(RUNNING)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")).thenReturn(update)
        `when`(build.status(UUID.fromString(update.id), UUID.fromString(update.memberId))).thenReturn(buildResponse(update, "unknown", "EXECUTION_EXPIRED"))

        val response = service.latest("work", ownerId)

        assertEquals(listOf<Any?>("j1", COMPLETED), listOf(response.id, response.status))
        assertEquals(PreprocessingUpdateResponse(update.id, "unknown", listOf(6, 7), "EXECUTION_EXPIRED"), response.update,
            "상태·사유는 build 응답과 같은 값(만료된 실행은 unknown)이고 회차는 고정한 manifest의 번호다")
    }

    @Test fun `latest reports update as null without an update job and falls back to the mirror row without a build row`() {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(COMPLETED, "j1"))
        assertNull(service.latest("work", ownerId).update)

        val update = updateJob(FAILED).apply { failedReason = "WORLD_CHANGED" }
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")).thenReturn(update)
        assertEquals(PreprocessingUpdateResponse(update.id, FAILED, listOf(6, 7), "WORLD_CHANGED"), service.latest("work", ownerId).update)
    }

    @Test fun `owner summary prefers the running older retry to the newest completed update`() {
        ready()
        val older = updateJob(RUNNING, listOf(6))
        `when`(jobs.findFirstByWorkIdAndKindAndStatusInOrderByCreatedAtDesc("work", "update", setOf(QUEUED, RUNNING, LOADING))).thenReturn(older)

        assertEquals(PreprocessingUpdateResponse(older.id, RUNNING, listOf(6), null), service.latest("work", ownerId).update)
        verify(jobs, never()).findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")
    }

    @Test fun `an update job never decides the initial start`() {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(COMPLETED, "old"))
        assertEquals(409, rejected { service.start("work", ownerId) }.status)
        verify(jobs, never()).findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")
    }

    // ---- startUpdate: 첫 발행이 커밋된 뒤 발행 회차로 세계관 초안을 업데이트하는 작업 ----

    private val newEpisodes = ManuscriptBuildInput(listOf(ManuscriptBuildSource(6, "e6", "v6", "6화", "발행된 6화")))
    private val filterProbes = listOf(1 to "v1", 2 to "v2", 5 to "v5", 6 to "v6", 7 to "v7", 8 to "v8", 6 to "v6-replaced", 999 to "x")
    @Suppress("UNCHECKED_CAST")
    private fun anyWanted(): (Int, String) -> Boolean =
        any(Function2::class.java) as? ((Int, String) -> Boolean) ?: { _, _ -> true }
    /** [freezeUpdate]가 넘기는 wanted가 excluded·only와 같은지 프로브로 검사한 뒤 [result]를 돌려준다. */
    private fun stubPublished(result: ManuscriptBuildInput?, excluded: Set<ManuscriptBuildVersion>, only: Set<Int>? = null) {
        doAnswer { call ->
            assertEquals("work", call.getArgument<String>(0))
            val wanted = call.getArgument<Function2<Int, String, Boolean>>(1)
            val expected = { n: Int, v: String -> (only == null || n in only) && !excluded.blocks(n, v) }
            for ((n, v) in filterProbes) assertEquals(expected(n, v), wanted.invoke(n, v), "wanted $n/$v")
            result
        }.`when`(snapshot).readPublished(anyString(), anyWanted())
    }

    @Test fun `member start reserves credit and progress settles or releases`() {
        val owner = "00000000-0000-0000-0000-000000000001"
        `when`(build.frozenVersions(anyString() ?: "", anyString() ?: "", anyString() ?: ""))
            .thenReturn(listOf(ManuscriptBuildVersion(1, "v1")))
        `when`(jobs.lock(anyString())).thenAnswer { call ->
            savedJobs().lastOrNull()?.takeIf { it.id == call.arguments[0] }
                ?: job(QUEUED, call.arguments[0] as String).apply { memberId = owner }
        }
        `when`(jobs.findById(anyString() ?: "")).thenAnswer { call ->
            Optional.ofNullable(savedJobs().lastOrNull { it.id == call.arguments[0] })
        }
        service.start("work", owner)
        val reservedKey = mockingDetails(credits).invocations.single { it.method.name == "reserve" }.arguments[1] as String
        assertTrue(reservedKey.startsWith("world-preprocessing:"))
        assertEquals(savedJobs().single().creditKey, reservedKey)
        reset(credits)
        service.progress(savedJobs().single().id, PreprocessingProgressRequest("loading", 0, 0, emptyList(), credits = BigDecimal("12.5")))
        verify(credits).settle(eq(owner) ?: "", eq(reservedKey) ?: "", eq(BigDecimal("12.5")) ?: BigDecimal.ZERO)
        reset(credits)
        service.progress(savedJobs().single().id, PreprocessingProgressRequest("loading", 0, 0, emptyList(), failed = "AI_TIMEOUT"))
        verify(credits).release(eq(owner) ?: "", eq(reservedKey) ?: "")
    }

    @Test fun `retry after a closed reservation uses a new credit key`() {
        // 해제·정산으로 닫힌 예약 키를 재쓰면 Core 409 RESERVATION_CLOSED → Content 502. 재시도마다 새 키(#52).
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = failedJob(listOf(2)).apply { this.id = id; creditKey = "world-preprocessing:$id:old" }
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenReturn(ManuscriptBuildResponse(UUID.fromString(id), world, "queued", 0, 3, null, null, emptyList(), 0, "member-key"))

        service.retry(id)

        val reservedKey = mockingDetails(credits).invocations.single { it.method.name == "reserve" }.arguments[1] as String
        verify(credits).release(eq(ownerId) ?: "", eq("world-preprocessing:$id:old") ?: "")
        assertNotEquals("world-preprocessing:$id:old", reservedKey)
        assertNotEquals("world-preprocessing:$id", reservedKey)
        assertEquals(failed.creditKey, reservedKey)
        assertTrue(reservedKey.startsWith("world-preprocessing:$id:"))
        assertEquals(listOf(PreprocessingAiRequest(id, "work", listOf(2), BigDecimal("100"), "res")), aiRequests())
    }

    @Test fun `retry with null creditKey releases the legacy key before a new reservation`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = failedJob(listOf(2)).apply { this.id = id; creditKey = null }
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenReturn(ManuscriptBuildResponse(UUID.fromString(id), world, "queued", 0, 3, null, null, emptyList(), 0, "member-key"))

        service.retry(id)

        verify(credits).release(eq(ownerId) ?: "", eq("world-preprocessing:$id") ?: "")
        val reservedKey = mockingDetails(credits).invocations.single { it.method.name == "reserve" }.arguments[1] as String
        assertNotEquals("world-preprocessing:$id", reservedKey)
        assertTrue(reservedKey.startsWith("world-preprocessing:$id:"))
    }

    @Test fun `queued resume with null creditKey reuses the legacy key without releasing`() {
        val id = UUID.randomUUID().toString()
        val queued = job(QUEUED, id).apply { creditKey = null }
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(queued)
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.matches(eq(id) ?: "", eq(UUID.fromString(ownerId)) ?: UUID.randomUUID(), any(ManuscriptBuildRequest::class.java) ?: ManuscriptBuildRequest(world, "k", true)))
            .thenReturn(true)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenReturn(ManuscriptBuildResponse(UUID.fromString(id), world, "queued", 0, 3, null, null, emptyList(), 0, "member-key"))

        service.start("work", ownerId, ManuscriptBuildRequest(world, "member-key", true))

        val reservedKey = mockingDetails(credits).invocations.single { it.method.name == "reserve" }.arguments[1] as String
        assertEquals("world-preprocessing:$id", reservedKey)
        verify(credits, never()).release(anyString(), anyString())
        assertNull(queued.creditKey)
    }

    @Test fun `start uses refreshed loading status when world is unknown and content still shows running`() {
        // lock이 다른 인스턴스를 주면 also는 갱신된 loading을 버리고 ownerView로 빠진다. let이면 handOff(#71).
        val id = UUID.randomUUID().toString()
        val stale = job(RUNNING, id).apply { worldId = world; done = 0 }
        val locked = job(RUNNING, id).apply { worldId = world; done = 0 }
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(stale)
        `when`(jobs.lock(id)).thenReturn(locked)
        `when`(jobs.findById(id)).thenReturn(Optional.of(locked))
        `when`(build.prepSnapshot(id, "work", ownerId)).thenReturn(
            PrepSnapshot(listOf(ManuscriptBuildVersion(1, "v1")), "unknown", false, 1, emptyList(), null),
        )
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.matches(eq(id) ?: "", eq(UUID.fromString(ownerId)) ?: UUID.randomUUID(), any(ManuscriptBuildRequest::class.java) ?: ManuscriptBuildRequest(world, "k", true)))
            .thenReturn(true)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenReturn(ManuscriptBuildResponse(UUID.fromString(id), world, "unknown", 1, 3, null, null, emptyList(), 0, "member-key"))

        val response = service.start("work", ownerId, ManuscriptBuildRequest(world, "member-key", true))

        assertEquals(LOADING, locked.status)
        assertEquals(RUNNING, stale.status)
        assertEquals(1, aiRequests().size)
        assertEquals(LOADING, response.status)
    }

    @Test fun `retry renews credit key from a fresh lock so world status is not overwritten`() {
        // 트랜잭션 밖 엔티티를 saveAndFlush하면 pull-refresh가 쓴 status·done을 덮는다. 새 키는 lock 후 creditKey만 저장(#52).
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = failedJob(listOf(2)).apply { this.id = id; creditKey = "world-preprocessing:$id:old" }
        val afterWorld = job(RUNNING, id).apply { done = 2; creditKey = "world-preprocessing:$id:old"; failedEpisodes = listOf(2) }
        var locks = 0
        `when`(jobs.lock(id)).thenAnswer {
            locks += 1
            // 1=검증 claim, 2=requeue claim, 3=creditKey 갱신 claim(World가 바꾼 행).
            if (locks <= 2) failed else afterWorld
        }
        `when`(jobs.findById(id)).thenReturn(Optional.of(failed))
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenReturn(ManuscriptBuildResponse(UUID.fromString(id), world, "queued", 0, 3, null, null, emptyList(), 0, "member-key"))

        service.retry(id)

        assertEquals(RUNNING, afterWorld.status)
        assertEquals(2, afterWorld.done)
        assertTrue(afterWorld.creditKey!!.startsWith("world-preprocessing:$id:"))
        assertNotEquals("world-preprocessing:$id:old", afterWorld.creditKey)
        verify(credits).release(eq(ownerId) ?: "", eq("world-preprocessing:$id:old") ?: "")
    }

    @Test fun `retry fails when world status lookup fails instead of running free`() {
        val id = UUID.randomUUID().toString()
        `when`(build.frozenVersions(id, "work", ownerId)).thenReturn(listOf(1, 2, 5).map { ManuscriptBuildVersion(it, "v$it") })
        `when`(build.requeueSnapshot(id)).thenReturn(true)
        val failed = failedJob(listOf(2)).apply { this.id = id }
        lockJob(failed)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failed)
        `when`(build.status(UUID.fromString(id), UUID.fromString(ownerId)))
            .thenThrow(ContentFailure(502, "World 연동에 실패했습니다."))

        val error = rejected { service.retry(id) }
        assertEquals(502, error.status)
        verify(credits, never()).reserve(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)
        verifyNoInteractions(ai)
    }

    @Test fun `publish auto intake does not reserve credit`() {
        ready()
        reset(credits)
        assertEquals("STARTED", service.startUpdate("work", ownerId, "ev-6"))
        verify(credits, never()).reserve(anyString(), anyString(), any(BigDecimal::class.java) ?: BigDecimal.ONE)
    }

    private fun ready(openOnWorld: Boolean = false, reflected: Set<ManuscriptBuildVersion> = buildVersions(1, 2, 5), failedUpdates: Set<ManuscriptBuildVersion> = emptySet()) {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(COMPLETED, "initial-job").apply { worldId = world })
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(openOnWorld, reflected, failedUpdates))
        stubPublished(newEpisodes, reflected)
    }
    private fun updatePrepareFails(error: Throwable) {
        doThrow(error).`when`(build).prepareUpdate(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        `when`(jobs.lock(anyString())).thenAnswer { savedJobs().last() }
    }
    private fun noUpdateJob() {
        verify(jobs, never()).saveAndFlush(anyJob())
        verify(build, never()).prepareUpdate(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        verifyNoInteractions(ai)
    }

    @Test fun `a replacement does not create a world or retry an initial build`() {
        `when`(works.findById("work")).thenReturn(Optional.of(work.copyUnlinked()))
        assertEquals("NO_WORLD", service.startUpdate("work", ownerId, "ev-2b", allowInitial = false))
        `when`(works.findById("work")).thenReturn(Optional.of(work))
        assertEquals("INITIAL_NOT_COMPLETED", service.startUpdate("work", ownerId, "ev-2b", allowInitial = false))
        noInitialJob()
    }

    @Test fun `a first publish queues an update job for the episodes the world lacks and hands it to the AI service`() {
        ready()

        assertEquals("STARTED", service.startUpdate("work", ownerId, "ev-6"))

        val saved = savedJobs().single()
        assertEquals(listOf<Any?>("work", world, ownerId, QUEUED, 0, 1, "update"), listOf(saved.workId, saved.worldId, saved.memberId, saved.status, saved.done, saved.total, saved.kind))
        assertEquals(listOf(PreprocessingAiRequest(saved.id, "work", listOf(6))), aiRequests())
        val order = inOrder(jobs, build, ai)
        order.verify(jobs).saveAndFlush(anyJob())
        order.verify(build).prepareUpdate(UUID.fromString(saved.id), "work", UUID.fromString(ownerId), ManuscriptBuildRequest(world, "publish:ev-6", true), newEpisodes)
        order.verify(ai).accept(anyRequest())
        verify(build, never()).failQueued(anyUuid(), anyUuid(), anyString())
        // 연결된 세계관이 있으면 최초 구축을 접수하지 않고 Fork 판정도 묻지 않는다.
        verify(build, never()).prepare(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        verifyNoInteractions(worlds)
    }

    @Test fun `nothing is queued without a live work, while the initial build is open or completed for another world, or while the world has an open job`() {
        ready()
        `when`(works.findById("work")).thenReturn(Optional.of(work.copyOwner("other")))
        assertEquals("NO_WORK", service.startUpdate("work", ownerId, "ev-6"))
        `when`(works.findById("work")).thenReturn(Optional.of(work))
        // 최초 구축이 진행 중이거나 다른 세계관으로 끝났으면 업데이트도 최초 구축 재접수도 없다(실패했거나 없는 경우는 아래 시험이 재접수한다).
        for (initial in listOf(job(QUEUED), job(RUNNING), job(LOADING), job(COMPLETED), job(COMPLETED).apply { worldId = UUID.randomUUID() })) {
            `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(initial)
            assertEquals("INITIAL_NOT_COMPLETED", service.startUpdate("work", ownerId, "ev-6"), initial.status)
        }
        ready(openOnWorld = true)
        assertEquals("OPEN_JOB", service.startUpdate("work", ownerId, "ev-6"))
        noUpdateJob()
        noInitialJob()
    }

    @Test fun `no unreflected published episode means no job`() {
        ready()
        stubPublished(null, buildVersions(1, 2, 5))
        assertEquals("NO_NEW_EPISODES", service.startUpdate("work", ownerId, "ev-6"))
        noUpdateJob()
    }

    @Test fun `a disabled feature or a refused input preparation never throws and leaves no intake row`() {
        ready()
        doThrow(ContentFailure(503, "초기 세계관 구축은 아직 활성화되지 않았습니다.")).`when`(build).requireEnabled()
        assertEquals("HTTP_503", service.startUpdate("work", ownerId, "ev-6"))
        noUpdateJob()

        reset(build)
        ready()
        updatePrepareFails(ContentFailure(409, "세계관이 바뀌었어요.", "WORLD_CHANGED"))
        assertEquals("WORLD_CHANGED", service.startUpdate("work", ownerId, "ev-6"))
        verify(jobs).delete(savedJobs().single())
        verifyNoInteractions(ai)

        updatePrepareFails(IllegalStateException("원고 본문이 든 문구"))
        assertEquals("IllegalStateException", service.startUpdate("work", ownerId, "ev-7"), "예외 문구는 원고가 실릴 수 있어 종류만 돌려준다")
    }

    @Test fun `losing the open update race or reusing the request key is a code and never reaches the AI service`() {
        ready()
        doThrow(DataIntegrityViolationException("duplicate")).`when`(jobs).saveAndFlush(anyJob())
        assertEquals("HTTP_409", service.startUpdate("work", ownerId, "ev-6"))
        verifyNoInteractions(ai)

        `when`(build.requestKeyExists("work", "publish:ev-6")).thenReturn(true)
        assertEquals("PREPROCESSING_REQUEST_KEY_USED", service.startUpdate("work", ownerId, "ev-6"))
        verifyNoInteractions(ai)
    }

    @Test fun `a lost AI acceptance marks the update failed for manual retry`() {
        ready()
        doThrow(PreprocessingAiFailure("AI_TIMEOUT")).`when`(ai).accept(anyRequest())

        assertEquals("PREPROCESSING_AI_FAILED", service.startUpdate("work", ownerId, "ev-6"))

        val saved = savedJobs().single()
        verify(build).failQueued(UUID.fromString(saved.id), UUID.fromString(ownerId), "AI_INTAKE_FAILED")
    }

    // ---- 세계관이 없는 소설의 첫 발행: 비공개 세계관 최초 구축 접수(DEC-53 보완, 2026-11-25) ----

    private fun unlinked() = `when`(works.findById("work")).thenReturn(Optional.of(work.copyUnlinked()))
    private fun noInitialJob() {
        verify(jobs, never()).saveAndFlush(anyJob())
        verify(build, never()).prepare(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        verifyNoInteractions(ai)
    }

    @Test fun `a first publish of a work without a world starts a private world build for the saved episodes under a new world id`() {
        unlinked()

        assertEquals("INITIAL_STARTED", service.startUpdate("work", ownerId, "ev-6"))

        // 원고 가져오기의 자동 구축과 같은 start다: 저장 회차 전체(1·2·5화)를 최초 구축으로 접수하고 요청 키는 발행 버전이다.
        val saved = savedJobs().single()
        assertEquals(listOf<Any?>("work", ownerId, QUEUED, 3, "initial"), listOf(saved.workId, saved.memberId, saved.status, saved.total, saved.kind))
        val request = mockingDetails(build).invocations.single { it.method.name == "prepare" }.arguments[3] as ManuscriptBuildRequest
        assertEquals("publish:ev-6", request.key)
        assertTrue(request.consent)
        assertEquals(saved.worldId, request.worldId)
        assertNotEquals(world, request.worldId) // 연결된 세계관이 없던 작품이라 새 세계관 id다
        assertEquals(listOf(PreprocessingAiRequest(saved.id, "work", listOf(1, 2, 5))), aiRequests())
        verify(build, never()).prepareUpdate(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
    }

    @Test fun `a Fork that inherits the original's world gets no world build of its own`() {
        unlinked()
        `when`(worlds.inheritsWorld("work", ownerId)).thenReturn(true)

        assertEquals("NO_WORLD", service.startUpdate("work", ownerId, "ev-6"))

        noInitialJob()
        verify(snapshot, never()).read(anyString(), anyString())
    }

    @Test fun `a refused initial build never throws, is only a code, and leaves no second world for a work that already has an initial job`() {
        unlinked()
        // 최초 구축 작업이 이미 진행 중이거나 끝났으면(작가가 세계관 연결을 풀었어도) 새 세계관을 만들지 않는다.
        for (status in listOf(RUNNING, COMPLETED)) {
            `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(job(status, "old"))
            assertEquals("HTTP_409", service.startUpdate("work", ownerId, "ev-6"), status)
        }
        noInitialJob()
        // 기능이 꺼져 있거나 저장한 회차가 없으면 접수하지 않고 코드만 남는다.
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(null)
        doThrow(ContentFailure(503, "초기 세계관 구축은 아직 활성화되지 않았습니다.")).`when`(build).requireEnabled()
        assertEquals("HTTP_503", service.startUpdate("work", ownerId, "ev-6"))
        `when`(episodes.savedNumbers("work")).thenReturn(emptyList())
        assertEquals("HTTP_422", service.startUpdate("work", ownerId, "ev-6"))
        noInitialJob()
    }

    @Test fun `a failure after the initial build was taken never throws either, and the earlier failed job still allows the new one`() {
        unlinked()
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failedJob())
        doThrow(PreprocessingAiFailure("AI_TIMEOUT")).`when`(ai).accept(anyRequest())
        assertEquals("PREPROCESSING_AI_FAILED", service.startUpdate("work", ownerId, "ev-6"))
        assertEquals(1, savedJobs().size) // 마지막이 실패한 작업이면 새 최초 구축을 접수한다(AI가 받았는지 모르는 502는 실패로 덮지 않고 queued로 둔다)

        doThrow(IllegalStateException("원고 본문이 든 문구")).`when`(build).prepare(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        `when`(jobs.lock(anyString())).thenAnswer { savedJobs().last() }
        assertEquals("IllegalStateException", service.startUpdate("work", ownerId, "ev-7"), "예외 문구는 원고가 실릴 수 있어 종류만 돌려준다")
    }

    // ---- 최초 구축이 실패했거나 없으면 다음 발행이 같은 세계관에 다시 접수한다(2026-11-25 사용자 결정, 발행 진입점만) ----

    @Test fun `a failed initial build is submitted again at the next publish on the same world, never on a new one`() {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failedJob())

        assertEquals("INITIAL_STARTED", service.startUpdate("work", ownerId, "ev-7"))

        // 같은 세계관에 새 최초 구축 작업을 접수한다(원고 가져오기로 시작했다 실패한 세계관도 같다). 업데이트는 접수하지 않고 Fork 판정도 묻지 않는다.
        val saved = savedJobs().single()
        assertEquals(listOf<Any?>("work", world, QUEUED, "initial"), listOf(saved.workId, saved.worldId, saved.status, saved.kind))
        val request = mockingDetails(build).invocations.single { it.method.name == "prepare" }.arguments[3] as ManuscriptBuildRequest
        assertEquals(ManuscriptBuildRequest(world, "publish:ev-7", true), request)
        assertEquals(listOf(PreprocessingAiRequest(saved.id, "work", listOf(1, 2, 5))), aiRequests())
        verify(build, never()).prepareUpdate(anyUuid(), anyString(), anyUuid(), anyBuildRequest(), anyInput())
        verifyNoInteractions(worlds)
    }

    @Test fun `a linked world that never had an initial build gets one at the next publish`() {
        // 마지막 최초 구축 작업이 없다(Mockito 기본 null): 연결만 있는 세계관에도 같은 세계관으로 접수한다.
        assertEquals("INITIAL_STARTED", service.startUpdate("work", ownerId, "ev-7"))

        val saved = savedJobs().single()
        assertEquals(listOf<Any?>(world, "initial"), listOf(saved.worldId, saved.kind))
        assertEquals(ManuscriptBuildRequest(world, "publish:ev-7", true), mockingDetails(build).invocations.single { it.method.name == "prepare" }.arguments[3])
    }

    @Test fun `a failed initial build whose load needs a review is not submitted again, and a finished update never retries`() {
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(failedJob())
        // 적재 결과 확인이 필요하면 start가 거절한다: 새 작업도 AI 접수도 없고 코드만 남는다.
        doReturn(true).`when`(build).requiresLoadReview(nullable(UUID::class.java), anyList() ?: emptyList())
        assertEquals("PREPROCESSING_LOAD_REVIEW_REQUIRED", service.startUpdate("work", ownerId, "ev-7"))
        noInitialJob()
        // 재접수는 발행 진입점만 한다: 업데이트 작업 종료 뒤 이어서 접수하는 쪽은 최초 구축을 건드리지 않는다.
        doReturn(false).`when`(build).requiresLoadReview(nullable(UUID::class.java), anyList() ?: emptyList())
        service.continueUpdate(ManuscriptBuildFinished(UUID.randomUUID(), 2, "work", world, UUID.fromString(ownerId)))
        noInitialJob()
    }

    @Test fun `a terminal update queues the published backlog without another publish and an open successor blocks duplicate intake`() {
        ready()
        val finished = ManuscriptBuildFinished(UUID.randomUUID(), 2, "work", world, UUID.fromString(ownerId))
        service.continueUpdate(finished)

        val saved = savedJobs().single()
        assertEquals(listOf(PreprocessingAiRequest(saved.id, "work", listOf(6))), aiRequests())
        val order = inOrder(build, snapshot, works, jobs)
        order.verify(build).worldPrep("work", world)
        order.verify(snapshot).readPublished(anyString(), anyWanted())
        order.verify(works).lockAll(listOf("work"))
        order.verify(build).prepareUpdate(UUID.fromString(saved.id), "work", UUID.fromString(ownerId),
            ManuscriptBuildRequest(world, "continue:${finished.jobId}:2", true), newEpisodes)

        ready(openOnWorld = true)
        service.continueUpdate(finished)
        assertEquals(1, aiRequests().size)
    }

    @Test fun `continue-update pull-refreshes a stale open Content update so a successor can be accepted`() {
        ready()
        val stale = updateJob(RUNNING, listOf(6))
        lockJob(stale)
        `when`(jobs.findByWorkIdAndStatus("work", RUNNING)).thenReturn(listOf(stale))
        `when`(build.prepSnapshot(stale.id, "work", ownerId)).thenReturn(
            PrepSnapshot(listOf(ManuscriptBuildVersion(6, "v6")), "completed", false, 1, emptyList(), null),
        )
        `when`(jobs.saveAndFlush(anyJob())).thenAnswer { call ->
            val row = call.arguments[0] as PreprocessingJobEntity
            if (row !== stale && row.kind == "update" && row.status == QUEUED && stale.status == RUNNING)
                throw DataIntegrityViolationException("open update unique")
            savedStates += row.status to row.failedReason
            row
        }
        val finished = ManuscriptBuildFinished(UUID.randomUUID(), 2, "work", world, UUID.fromString(ownerId))

        service.continueUpdate(finished)

        assertEquals(COMPLETED, stale.status)
        assertEquals(listOf(listOf(6)), aiRequests().map { it.episodes })
        verify(build).prepSnapshot(stale.id, "work", ownerId)
    }

    @Test fun `completedInitialBuild pull-refreshes a stale open initial before answering`() {
        val initial = job(RUNNING, "init").apply { worldId = world }
        lockJob(initial)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "initial")).thenReturn(initial)
        `when`(build.prepSnapshot("init", "work", ownerId)).thenReturn(
            PrepSnapshot(listOf(ManuscriptBuildVersion(1, "v1")), "completed", false, 1, emptyList(), null),
        )

        assertTrue(service.completedInitialBuild("work", world))
        assertEquals(COMPLETED, initial.status)
        verify(build).prepSnapshot("init", "work", ownerId)
    }

    @Test fun `automatic intake skips failed manifests both on job completion and on a new first publish`() {
        ready()
        val untouched = ManuscriptBuildInput(listOf(ManuscriptBuildSource(8, "e8", "v8", "8화", "발행된 8화")))
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5), buildVersions(6, 7)))
        stubPublished(untouched, buildVersions(1, 2, 5) + buildVersions(6, 7))

        service.continueUpdate(ManuscriptBuildFinished(UUID.randomUUID(), 2, "work", world, UUID.fromString(ownerId)))
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5, 8), emptySet()))
        stubPublished(null, buildVersions(1, 2, 5, 8))
        assertEquals("NO_NEW_EPISODES", service.startUpdate("work", ownerId, "ev-9"))

        assertEquals(listOf(listOf(8)), aiRequests().map { it.episodes })
    }

    @Test fun `an older failed update can be retried after the newer update ends`() {
        val old = updateJob(FAILED, listOf(6, 7)).apply { failedEpisodes = listOf(7) }
        lockJob(old)
        val newer = updateJob(COMPLETED, listOf(8))
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")).thenReturn(newer)
        `when`(build.requeueSnapshot(old.id)).thenReturn(true)
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(true, buildVersions(1, 2, 5), emptySet()))
        assertEquals(409, rejected { service.retry(old.id) }.status)
        verifyNoInteractions(ai)

        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5, 8) + ManuscriptBuildVersion(7, "v7-before"), emptySet()))
        assertEquals(QUEUED, service.retry(old.id).status)
        assertEquals(listOf(listOf(7)), aiRequests().map { it.episodes })
    }

    // ---- retry: 이미 다른 completed 작업으로 반영된 회차가 있으면 거절 ----

    @Test fun `retrying a source changed update freezes the current published versions in a new job`() {
        val old = updateJob(FAILED, listOf(6, 7)).apply { failedReason = "SOURCE_CHANGED" }
        val current = ManuscriptBuildInput(listOf(ManuscriptBuildSource(6, "e6", "v6-replaced", "6화", "새 발행본")))
        lockJob(old)
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5, 7), emptySet()))
        stubPublished(current, buildVersions(1, 2, 5, 7), only = setOf(6, 7))

        val retried = service.retry(old.id)

        assertNotEquals(old.id, retried.id)
        assertEquals(FAILED, old.status)
        verify(build, never()).requeueSnapshot(old.id)
        verify(build).prepareUpdate(UUID.fromString(retried.id), "work", UUID.fromString(ownerId),
            ManuscriptBuildRequest(world, "retry:${retried.id}", true), current)
        assertEquals(listOf(PreprocessingAiRequest(retried.id, "work", listOf(6))), aiRequests())
    }

    @Test fun `retrying a source changed update without remaining current published sources refuses intake`() {
        val old = updateJob(FAILED, listOf(6)).apply { failedReason = "SOURCE_CHANGED" }
        lockJob(old)
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5), emptySet()))
        stubPublished(null, buildVersions(1, 2, 5), only = setOf(6))

        val failure = rejected { service.retry(old.id) }
        assertEquals(409, failure.status)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)
    }

    @Test fun `retrying an update job whose episodes another completed job already holds is 409`() {
        val old = updateJob(FAILED, listOf(6, 7)).apply { failedEpisodes = listOf(7) }
        lockJob(old)
        `when`(jobs.findFirstByWorkIdAndKindOrderByCreatedAtDesc("work", "update")).thenReturn(old)
        `when`(build.requeueSnapshot(old.id)).thenReturn(true)
        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(7), emptySet()))

        assertEquals(409, rejected { service.retry(old.id) }.status)
        assertEquals(FAILED, old.status)
        verify(jobs, never()).saveAndFlush(anyJob())
        verifyNoInteractions(ai)

        `when`(build.worldPrep("work", world)).thenReturn(WorldPrepStatus(false, buildVersions(1, 2, 5), emptySet()))
        assertEquals(QUEUED, service.retry(old.id).status)
        assertEquals(listOf(PreprocessingAiRequest(old.id, "work", listOf(7))), aiRequests())
    }

    private fun WorkEntity.copyUnlinked() = WorkEntity(id = id, ownerId = ownerId, title = title)
    private fun WorkEntity.copyOwner(owner: String) = WorkEntity(id = id, ownerId = owner, title = title, worldStudioId = worldStudioId)
    private fun WorkEntity.copyDeleted() = WorkEntity(id = id, ownerId = ownerId, title = title, deletedAt = t0)
}
