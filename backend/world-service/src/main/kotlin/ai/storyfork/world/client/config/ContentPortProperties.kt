package ai.storyfork.world.client.config

import java.net.URI
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("app.content-port")
data class ContentPortProperties(
    var baseUrl: URI = URI.create("http://127.0.0.1:8081"),
    var connectTimeout: Duration = Duration.ofSeconds(1),
    var readTimeout: Duration = Duration.ofSeconds(3),
)
