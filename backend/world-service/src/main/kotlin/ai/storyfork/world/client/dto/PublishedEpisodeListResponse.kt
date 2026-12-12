package ai.storyfork.world.client.dto

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

data class PublishedEpisodeListResponse @JsonCreator(mode = JsonCreator.Mode.DELEGATING) constructor(
    @get:JsonValue val items: List<PublishedEpisodeResponse>,
)
