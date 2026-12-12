package ai.storyfork.world.client.dto


data class VersionResponse(val id: String, val title: String, val body: String, val revision: Int, val episode: Int, val savedAt: String, val authorNote: String = "")
