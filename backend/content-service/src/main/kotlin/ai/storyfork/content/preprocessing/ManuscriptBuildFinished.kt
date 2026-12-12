package ai.storyfork.content.preprocessing

import java.util.UUID

/** World 구축 update 완료·실패 커밋 뒤 Content 후속 접수에 쓴다. */
data class ManuscriptBuildFinished(
    val jobId: UUID,
    val jobVersion: Long,
    val workId: String,
    val worldId: UUID,
    val owner: UUID,
)