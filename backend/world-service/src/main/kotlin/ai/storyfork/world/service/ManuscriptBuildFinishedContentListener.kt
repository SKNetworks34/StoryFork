package ai.storyfork.world.service

import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.dto.ManuscriptBuildContinueUpdateRequest
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

@Component
class ManuscriptBuildFinishedContentListener(private val content: WorkAccessClient) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** WorldStudio TX 커밋 뒤에만 Content continue-update를 부른다(커밋 전 호출은 OPEN_JOB 거절). */
    @TransactionalEventListener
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