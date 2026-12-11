package ai.storyfork.content._health.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HealthControllerTest {
    @Test fun `returns up with service name`() {
        val body = HealthController("storyfork-content-service").health()
        assertEquals("up", body.status)
        assertEquals("storyfork-content-service", body.service)
    }
}
