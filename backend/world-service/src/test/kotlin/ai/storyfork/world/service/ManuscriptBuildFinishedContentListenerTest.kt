package ai.storyfork.world.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 후속 업데이트 접수는 World 트랜잭션 커밋 뒤에만 Content로 나간다(분리 전 @TransactionalEventListener). */
class ManuscriptBuildFinishedContentListenerTest {
    @Test fun `runs after the publishing transaction commits`() {
        assertNotNull(ManuscriptBuildFinishedContentListener::class.java.getAnnotation(Component::class.java))
        val listener = AnnotatedElementUtils.findMergedAnnotation(
            ManuscriptBuildFinishedContentListener::class.java.getMethod("onFinished", ManuscriptBuildFinished::class.java),
            TransactionalEventListener::class.java,
        )
        assertNotNull(listener)
        assertEquals(TransactionPhase.AFTER_COMMIT, listener!!.phase)
    }
}
