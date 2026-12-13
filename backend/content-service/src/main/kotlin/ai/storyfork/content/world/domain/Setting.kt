package ai.storyfork.content.world.domain

data class Setting(
    val id: String = "", val versionId: String = "", val name: String = "", val content: String = "",
    val category: String = "규칙", val tags: List<String> = emptyList(), val visibility: String = "private",
    val fromEpisode: Int = 1, val toEpisode: Int? = null, val knownBy: List<String> = emptyList(), val evidence: String = "",
)
