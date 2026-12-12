package ai.storyfork.world.client.dto

/** 원고 구축용 발행 회차 한 줄(Content world-port). */
data class PublishedBuildEpisode(
    val number: Int,
    val episodeId: String,
    val rowId: String,
    val versionId: String,
    val title: String,
    val body: String,
)
