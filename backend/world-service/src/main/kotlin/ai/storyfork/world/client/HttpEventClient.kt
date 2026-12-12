package ai.storyfork.world.client

import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

class HttpEventClient(private val client: RestClient) : EventClient {
    override fun save(request: ContentEventRequest): ContentEventResponse =
        try {
            client.post().uri("/internal/v1/world-port/events").body(request).retrieve()
                .body(ContentEventResponse::class.java)
                ?: throw EventSaveFailure(definitive = false)
        } catch (e: RestClientResponseException) {
            val status = e.statusCode.value()
            // 서비스 토큰 401/403·연결 실패는 확정이 아니다(D7: 제한을 되돌리지 않음).
            throw EventSaveFailure(definitive = status in 400..499 && status !in listOf(401, 403), status = status)
        } catch (_: ResourceAccessException) {
            throw EventSaveFailure(definitive = false)
        } catch (_: RestClientException) {
            throw EventSaveFailure(definitive = false)
        }
}
