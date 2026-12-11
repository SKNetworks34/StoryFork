package ai.storyfork.world.client

import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse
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
            throw EventSaveFailure(definitive = status in 400..499, status = status)
        } catch (_: RestClientException) {
            throw EventSaveFailure(definitive = false)
        }
}
