package ai.storyfork.content.worldclient.config

import java.net.URI
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("app.world-port")
data class WorldPortProperties(
    var baseUrl: URI = URI.create("http://127.0.0.1:8083"),
    var connectTimeout: Duration = Duration.ofSeconds(1),
    var readTimeout: Duration = Duration.ofSeconds(3),
    /** draft·inherited·public detail(계약 §8). */
    var longReadTimeout: Duration = Duration.ofSeconds(12),
    /** 초기 분석: World→AI(12s)보다 길어 World 오류가 먼저 온다. */
    var analyzeReadTimeout: Duration = Duration.ofSeconds(20),
    /** manuscript load·build(계약 §8). */
    var manuscriptReadTimeout: Duration = Duration.ofSeconds(75),
)
