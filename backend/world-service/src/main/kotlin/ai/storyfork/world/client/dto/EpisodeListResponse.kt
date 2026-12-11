package ai.storyfork.world.client.dto

import com.fasterxml.jackson.annotation.JsonValue

data class EpisodeListResponse(@get:JsonValue val items: List<EpisodeResponse>)
