package ai.storyfork.content.world.service

import ai.storyfork.content.preprocessing.ManuscriptBuildFinished
import ai.storyfork.content.world.studio.entity.ManuscriptBuildJob
import org.springframework.context.ApplicationEventPublisher

internal fun ApplicationEventPublisher.updateFinished(job: ManuscriptBuildJob) {
    if (job.kind == "update") publishEvent(
        ManuscriptBuildFinished(job.id, job.lockVersion, job.workId, job.worldId, job.ownerSubject),
    )
}
