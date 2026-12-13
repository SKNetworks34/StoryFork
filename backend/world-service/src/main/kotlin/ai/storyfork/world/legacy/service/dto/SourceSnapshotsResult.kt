package ai.storyfork.world.legacy.service.dto

data class SourceSnapshotsResult(val sourceWorldId: String, val before: List<SettingPayload>, val after: List<SettingPayload>)
