package ai.storyfork.world.storage.dto

data class StorageItem(
    val id: String,
    val kind: String,
    val title: String,
    val parentTitle: String,
    val bytes: Long,
)
