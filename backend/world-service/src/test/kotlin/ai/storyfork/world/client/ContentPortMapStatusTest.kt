package ai.storyfork.world.client

import ai.storyfork.world._common.exception.ContentFailure
import java.net.SocketTimeoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.web.client.ResourceAccessException

/** Content 포트 오류 본문 매핑은 HTTP 없이 단위로 고정한다(HttpContentPortClientTest는 unitTest 제외). */
class ContentPortMapStatusTest {
    @Test fun `mapStatus remaps service-token failures`() {
        val error = assertThrows(ContentFailure::class.java) { mapStatus(401, """{"detail":"no"}""") }
        assertEquals(502, error.status)
        assertEquals("Content 연동에 실패했습니다.", error.message)
        assertNull(error.code)
        assertEquals(409, assertThrows(ContentFailure::class.java) { mapStatus(409, "충돌") }.status)
    }

    @Test fun `mapStatus keeps Content detail and code from JSON body`() {
        val error = assertThrows(ContentFailure::class.java) {
            mapStatus(409, """{"detail":"이미 다른 소설에 연결된 세계관이에요.","code":"WORLD_ALREADY_LINKED"}""")
        }
        assertEquals(409, error.status)
        assertEquals("이미 다른 소설에 연결된 세계관이에요.", error.message)
        assertEquals("WORLD_ALREADY_LINKED", error.code)
    }

    @Test fun `ResourceAccessException helper is 502`() {
        assertEquals(502, assertThrows(ContentFailure::class.java) {
            throw contentPortFailure(ResourceAccessException("timeout", SocketTimeoutException()))
        }.status)
    }
}
