package ai.storyfork.content.world.client.dto

/** 원고 구축용 발행 회차 한 줄(Content 표 → World 포트). */
data class PublishedBuildEpisode(
    val number: Int,
    val episodeId: String,
    val rowId: String,
    val versionId: String,
    val title: String,
    val body: String,
)
