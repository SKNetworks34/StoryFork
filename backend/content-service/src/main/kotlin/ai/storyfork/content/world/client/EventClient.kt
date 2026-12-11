package ai.storyfork.content.world.client

import ai.storyfork.content.interest.entity.ContentEventOutboxEntity

/** World → Content 알림 outbox 저장. 호출자와 같은 트랜잭션에서 커밋·롤백된다. */
interface EventClient {
    fun save(entity: ContentEventOutboxEntity): ContentEventOutboxEntity
}
