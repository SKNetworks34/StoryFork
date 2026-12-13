package ai.storyfork.content.worldclient

import ai.storyfork.content._common.exception.ContentFailure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClientException

class HttpWorldPortSupportTest {
    @Test fun `RestClientException decoding failure is 502`() {
        val error = assertThrows(ContentFailure::class.java) {
            callWorld<Any> { throw RestClientException("decode failed") }
        }
        assertEquals(502, error.status)
        assertEquals("World 연동에 실패했습니다.", error.message)
    }

    @Test fun `null body bang-bang is 502`() {
        val error = assertThrows(ContentFailure::class.java) {
            callWorld {
                val body: String? = null
                body!!
            }
        }
        assertEquals(502, error.status)
        assertEquals("World 연동에 실패했습니다.", error.message)
    }
}
