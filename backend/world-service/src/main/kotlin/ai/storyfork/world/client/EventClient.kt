package ai.storyfork.world.client

import ai.storyfork.world.client.dto.ContentEventRequest
import ai.storyfork.world.client.dto.ContentEventResponse

/** World → Content 알림 outbox 저장(HTTP). */
interface EventClient {
    fun save(request: ContentEventRequest): ContentEventResponse
}

/** Content events 호출 실패. [definitive]면 4xx(되돌림), 아니면 응답 없음·5xx(재시도). */
class EventSaveFailure(val definitive: Boolean, val status: Int? = null) : RuntimeException("event save failed")
