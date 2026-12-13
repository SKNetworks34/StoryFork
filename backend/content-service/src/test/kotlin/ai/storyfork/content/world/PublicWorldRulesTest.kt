package ai.storyfork.content.world

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.world.domain.cardImageId
import ai.storyfork.content.world.domain.readerUpto
import ai.storyfork.content.world.domain.revealFromEpisode
import ai.storyfork.content.world.domain.shownCardEpisode
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Content가 쓰는 공개 카드 규칙(노출 판정·독자 공개 회차·카드 이미지 id). Spring·DB 없이 돈다. */
class PublicWorldRulesTest {
    @Test fun `the reader reveal episode is read only from a top-level whole number of at least one`() {
        assertEquals(3, revealFromEpisode(mapOf("revealFromEpisode" to 3, "studio" to mapOf("item" to "x"))))
        // jsonb 숫자는 매퍼에 따라 Int·Long·BigDecimal·Double 어느 타입으로도 올 수 있어 값으로 읽는다(JSON에는 정수·실수 구분이 없어 3.0은 3이다).
        assertEquals(1, revealFromEpisode(mapOf("revealFromEpisode" to 1L)))
        assertEquals(3, revealFromEpisode(mapOf("revealFromEpisode" to java.math.BigDecimal("3"))))
        assertEquals(3, revealFromEpisode(mapOf("revealFromEpisode" to 3.0)))
        assertEquals(Int.MAX_VALUE, revealFromEpisode(mapOf("revealFromEpisode" to Int.MAX_VALUE)))
        // 없거나 정수(1 이상)가 아니면 독자에게 숨긴다: 문자열·소수·0·음수·범위 밖·다른 타입.
        listOf(null, "3", 2.5, 0, -1, Long.MAX_VALUE, Double.NaN, true, listOf(3), mapOf("n" to 3)).forEach {
            assertNull(revealFromEpisode(mapOf("revealFromEpisode" to it)), it.toString())
        }
        assertNull(revealFromEpisode(emptyMap()))
        // 최상위 키만 읽는다. 화면이 쓰는 studio 구조 안의 값은 독자 공개가 아니다.
        assertNull(revealFromEpisode(mapOf("studio" to mapOf("revealFromEpisode" to 3))))
    }

    /** 비공개+회차N / 공개+회차N / 공개+없음 / 비공개+없음 네 조합이 기준 회차 N-1·N에서 어떻게 보이는지(DEC-53)다. */
    @Test fun `a card is shown from its reveal episode, from episode 1 when public without one, and never when author-only`() {
        val n = 3
        val atN = mapOf<String, Any?>("revealFromEpisode" to n)
        listOf("private", "public").forEach { visibility ->
            // 회차 값이 있으면 공개 여부와 무관하게 그 값이다. 기준 회차가 N 미만이면 숨는다.
            assertNull(shownCardEpisode("active", visibility, atN, n - 1), visibility)
            assertEquals(n, shownCardEpisode("active", visibility, atN, n), visibility)
            assertEquals(n, shownCardEpisode("active", visibility, atN, Int.MAX_VALUE), visibility)
            assertNull(shownCardEpisode("active", visibility, atN, 0), visibility)
        }
        // 공개이고 회차 값이 없는 기존 카드는 1화부터다(읽을 때 계산한다). 기준 회차가 0이면(공개된 회차가 없으면) 숨는다.
        assertEquals(1, shownCardEpisode("active", "public", emptyMap(), 1))
        assertEquals(1, shownCardEpisode("active", "public", emptyMap(), n))
        assertNull(shownCardEpisode("active", "public", emptyMap(), 0))
        // 비공개이고 회차 값이 없으면 작가 전용이다.
        listOf(0, 1, n - 1, n, Int.MAX_VALUE).forEach { assertNull(shownCardEpisode("active", "private", emptyMap(), it), it.toString()) }
        // 삭제된 카드는 어느 조합이든 보이지 않는다.
        listOf("private", "public").forEach { assertNull(shownCardEpisode("removed", it, atN, Int.MAX_VALUE)) }
        assertNull(shownCardEpisode("removed", "public", emptyMap(), Int.MAX_VALUE))
    }

    @Test fun `a reveal value that is present but unusable keeps the card author-only even when it is public`() {
        // 값이 있으나 읽을 수 없으면(문자열·소수·0·음수) 공개 1화로 되돌리지 않고 작가 전용으로 닫는다.
        listOf<Any?>("3", 2.5, 0, -1, true).forEach {
            assertNull(shownCardEpisode("active", "public", mapOf("revealFromEpisode" to it), 10), it.toString())
        }
        // 키가 있으면 JSON null도 읽을 수 없는 값이라 작가 전용이다. 키가 없을 때만 옛 공개 카드의 1화 규칙이다(DEC-53 계약: '키가 없고 visibility=public이면 1').
        assertNull(shownCardEpisode("active", "public", mapOf("revealFromEpisode" to null), 10))
        assertNull(shownCardEpisode("active", "private", mapOf("revealFromEpisode" to null), 10))
    }

    /** 연결된 소설이 없는 세계관(linked=false)은 카드의 공개 설정을 보지 않고 지우지 않은 카드를 모두 1화부터 보인다(DEC-53 보완). 저장된 값은 읽지 않으니 읽을 수 없는 값도 닫지 않는다. */
    @Test fun `without a linked novel every active card is shown from episode 1 whatever its reveal setting`() {
        val cases = listOf(
            "private" to emptyMap<String, Any?>(), "public" to emptyMap<String, Any?>(),
            "private" to mapOf<String, Any?>("revealFromEpisode" to 193), "public" to mapOf<String, Any?>("revealFromEpisode" to 193),
            "private" to mapOf<String, Any?>("revealFromEpisode" to null), "public" to mapOf<String, Any?>("revealFromEpisode" to "3"),
        )
        cases.forEach { (visibility, metadata) ->
            assertEquals(1, shownCardEpisode("active", visibility, metadata, 1, linked = false), "$visibility $metadata")
            // 삭제된 카드는 연결이 없어도 보이지 않는다.
            assertNull(shownCardEpisode("removed", visibility, metadata, 1, linked = false), "$visibility $metadata")
        }
    }

    @Test fun `linked is the default so the reader wiki and the Fork keep the card rules`() {
        val at193 = mapOf<String, Any?>("revealFromEpisode" to 193)
        assertNull(shownCardEpisode("active", "private", at193, 192))
        assertEquals(193, shownCardEpisode("active", "private", at193, 193))
        assertEquals(shownCardEpisode("active", "private", at193, 192, linked = true), shownCardEpisode("active", "private", at193, 192))
    }

    @Test fun `the reader upto query is optional but must be a whole number of at least one`() {
        assertNull(readerUpto(null))
        assertEquals(1, readerUpto("1"))
        assertEquals(12, readerUpto("12"))
        listOf("0", "-1", "", " 3", "x", "1.5", "2147483648").forEach {
            assertEquals(422, assertThrows(ContentFailure::class.java) { readerUpto(it) }.status, it)
        }
    }

    @Test fun `a card image id is the top level imageId when it is a standard UUID string, otherwise there is no image`() {
        val id = UUID.randomUUID()
        assertEquals(id, cardImageId(mapOf("imageId" to id.toString())))
        assertEquals(id, cardImageId(mapOf("imageId" to id.toString().uppercase())))
        assertEquals(id, cardImageId(mapOf("studio" to mapOf("item" to "x"), "imageId" to id.toString())))
        assertNull(cardImageId(emptyMap()))
        assertNull(cardImageId(mapOf("imageId" to null)))
        // 중첩된 키·UUID가 아닌 값·UUID.fromString이 받아 주는 축약형은 이미지가 아니다.
        assertNull(cardImageId(mapOf("studio" to mapOf("imageId" to id.toString()))))
        listOf("", " ", "x", "1-1-1-1-1", " $id", "$id ", "{$id}", id.toString().replace("-", ""), 42, true, mapOf("id" to id.toString()), listOf(id.toString())).forEach {
            assertNull(cardImageId(mapOf("imageId" to it)), it.toString())
        }
    }
}
