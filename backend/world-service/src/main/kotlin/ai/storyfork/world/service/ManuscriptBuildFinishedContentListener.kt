package ai.storyfork.world.service

import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.dto.ManuscriptBuildContinueUpdateRequest
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class ManuscriptBuildFinishedContentListener(private val content: WorkAccessClient) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun onFinished(event: ManuscriptBuildFinished) {
        try {
            content.continueManuscriptBuildUpdate(
                ManuscriptBuildContinueUpdateRequest(event.jobId, event.jobVersion, event.workId, event.worldId, event.owner),
            )
        } catch (error: RuntimeException) {
            log.warn(
                "세계관 업데이트 후속 접수 실패: work={} job={} — {}",
                event.workId, event.jobId, error.javaClass.simpleName,
            )
        }
    }
}