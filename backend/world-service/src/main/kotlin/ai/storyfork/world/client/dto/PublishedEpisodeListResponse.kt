package ai.storyfork.world.client.dto

import com.fasterxml.jackson.annotation.JsonValue

data class PublishedEpisodeListResponse(@get:JsonValue val items: List<PublishedEpisodeResponse>)
