package ai.storyfork.content.writingai

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.auth.service.CoreCreditService
import ai.storyfork.content.context.service.QaScopeGrants
import ai.storyfork.content.context.service.QaScopeService
import ai.storyfork.content.episode.service.EpisodeService
import ai.storyfork.content.fork.repository.ForkRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.WorkWorldService
import ai.storyfork.content.worldclient.WorldStudioClient
import ai.storyfork.content.writingai.client.WritingAiClient
import ai.storyfork.content.writingai.service.WritingAiService
import ai.storyfork.content.writingai.service.dto.WritingAiRequest
import java.math.BigDecimal
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import tools.jackson.databind.json.JsonMapper

/**
 * NV-03·NV-08: 집필 AI 호출은 운영자 비용이고 동기 턴은 요청 스레드를 호출이 끝날 때까지 붙잡는다.
 * 한 회원이 반복·동시에 보내도 회원별 분당 횟수와 동시 호출 수 상한을 넘으면 AI를 부르기 전에 429로 거절한다.
 * 채팅 SSE의 같은 상한은 AI가 따로 센다(DEC-73, `tests/orchestration/test_chat.py`).
 */
class WritingAiLimitTest {
    private val client = mock(WritingAiClient::class.java)
    private val credits = mock(CoreCreditService::class.java).also {
        `when`(it.reserve(anyString(), anyString(), org.mockito.ArgumentMatchers.any(BigDecimal::class.java) ?: BigDecimal.ONE)).thenReturn("res")
    }
    private val service = WritingAiService(mock(QaScopeService::class.java), QaScopeGrants(), client, mock(WorkAccessService::class.java),
        mock(EpisodeService::class.java), mock(ForkRepository::class.java), mock(WorkWorldService::class.java), mock(WorldStudioClient::class.java), credits)
    // 발행 회차가 없는 초안 대화: 소유·범위 확인이 모두 대역이라 새 턴 한 번이 곧 AI 호출 한 건이다.
    private val turn = WritingAiRequest(request = "길드 규칙은?", episode = 1)
    private val done = JsonMapper.builder().build().readTree("""{"status":"completed","credits":0}""")

    private fun run(owner: String = "owner") = service.run("work", owner, "Bearer $owner", turn)

    @Test
    fun `a member's 31st AI call within a minute is refused with 429`() {
        `when`(client.orchestrate(anyMap(), anyString())).thenReturn(done)
        repeat(30) { run() }
        val refused = assertThrows(ContentFailure::class.java) { run() }
        assertEquals(429, refused.status)
        assertEquals("AI 요청이 너무 많아요. 잠시 후 다시 시도해 주세요.", refused.message)
        verify(client, times(30)).orchestrate(anyMap(), anyString())
    }

    @Test
    fun `one member's simultaneous turns hold at most three AI calls and the rest are refused`() {
        val release = CountDownLatch(1)
        val inside = AtomicInteger()
        val peak = AtomicInteger()
        doAnswer { call ->
            // 느리게 응답하는 AI: owner의 호출만 release 때까지 요청 스레드를 붙잡는다.
            if (call.getArgument<String>(1) == "Bearer owner") {
                peak.accumulateAndGet(inside.incrementAndGet()) { a, b -> maxOf(a, b) }
                try { release.await(3, TimeUnit.SECONDS) } finally { inside.decrementAndGet() }
            }
            done
        }.`when`(client).orchestrate(anyMap(), anyString())
        val pool = Executors.newFixedThreadPool(8)
        try {
            val calls = List(8) { pool.submit(Callable<Throwable?> { runCatching { run() }.exceptionOrNull() }) }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (peak.get() + calls.count { it.isDone } < 8 && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(3, peak.get(), "한 회원이 AI 호출로 동시에 붙잡는 요청 스레드 수")
            run("other")  // 한도에 찬 동안에도 다른 회원의 요청은 막히지 않는다.
            release.countDown()
            val refused = calls.mapNotNull { it.get(5, TimeUnit.SECONDS) }
            assertEquals(List(5) { 429 }, refused.map { (it as ContentFailure).status })
            run()  // 호출이 끝나면 자리가 비어 같은 회원이 다시 보낼 수 있다.
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
