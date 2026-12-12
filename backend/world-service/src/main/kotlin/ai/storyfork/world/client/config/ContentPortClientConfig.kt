package ai.storyfork.world.client.config

import ai.storyfork.world._common.helper.buildRestClient
import ai.storyfork.world._common.helper.validateHttpBaseUrl
import ai.storyfork.world._common.helper.validatePositiveDuration
import ai.storyfork.world.client.EventClient
import ai.storyfork.world.client.HttpEventClient
import ai.storyfork.world.client.HttpWorkAccessClient
import ai.storyfork.world.client.HttpWorkLinkClient
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.WorkLinkClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ContentPortProperties::class)
class ContentPortClientConfig {
    @Bean
    fun contentPortRestClient(
        builder: RestClient.Builder,
        properties: ContentPortProperties,
        @Value("\${WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient {
        require(token.length >= 32 && token.none { it == '\r' || it == '\n' }) {
            "WORLD_SERVICE_TOKEN must contain at least 32 characters without line breaks"
        }
        validateHttpBaseUrl(properties.baseUrl, "app.content-port.base-url")
        validatePositiveDuration(properties.connectTimeout, "app.content-port.connect-timeout")
        validatePositiveDuration(properties.readTimeout, "app.content-port.read-timeout")
        return buildRestClient(
            builder.defaultHeader("X-World-Service-Token", token),
            properties.baseUrl,
            properties.connectTimeout,
            properties.readTimeout,
        )
    }

    @Bean fun workLinkClient(client: RestClient): WorkLinkClient = HttpWorkLinkClient(client)
    @Bean fun workAccessClient(client: RestClient): WorkAccessClient = HttpWorkAccessClient(client)
    @Bean fun eventClient(client: RestClient): EventClient = HttpEventClient(client)
}
