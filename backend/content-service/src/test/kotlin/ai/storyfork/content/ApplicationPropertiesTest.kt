package ai.storyfork.content

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ApplicationPropertiesTest {
    private fun mainProperties(): Properties {
        val properties = Properties()
        Files.newInputStream(Path.of("src/main/resources/application.properties")).use(properties::load)
        return properties
    }

    @Test
    fun `native defaults identify the service and bind only to its loopback port`() {
        val properties = mainProperties()

        assertEquals("storyfork-content-service", properties.getProperty("spring.application.name"))
        assertEquals("127.0.0.1", properties.getProperty("server.address"))
        assertEquals("8081", properties.getProperty("server.port"))
    }

    @Test
    fun `multipart limits fit a 50MB manuscript and its request part`() {
        val properties = mainProperties()

        assertEquals("50MB", properties.getProperty("spring.servlet.multipart.max-file-size"))
        assertEquals("51MB", properties.getProperty("spring.servlet.multipart.max-request-size"))
    }

    @Test
    fun `test resources do not shadow main application properties`() {
        assertFalse(Files.exists(Path.of("src/test/resources/application.properties")))
    }
}