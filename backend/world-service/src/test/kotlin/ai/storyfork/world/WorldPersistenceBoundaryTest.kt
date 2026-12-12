package ai.storyfork.world

import ai.storyfork.world.studio.entity.StudioWorld
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

class WorldPersistenceBoundaryTest {
    @Test fun `studio entities stay outside content entity scan and use their own schema`() {
        val studio = StudioWorld::class.java
        assertEquals("worldstudio", studio.getAnnotation(jakarta.persistence.Table::class.java).schema)
        assertTrue(studio.packageName.startsWith("ai.storyfork.world"))
        assertFalse(studio.packageName.startsWith("ai.storyfork.content.world.entity"))
    }

    @Test fun `content and studio repository scans never overlap`() {
        val studio = WorldStudioConfig::class.java.getAnnotation(EnableJpaRepositories::class.java).basePackages
        assertTrue(studio.isNotEmpty())
        for (pkg in studio) {
            assertFalse(pkg.startsWith("ai.storyfork.content"), "$pkg must stay outside content packages")
            assertTrue(pkg.startsWith("ai.storyfork.world"), "$pkg must stay under world")
        }
    }
}
