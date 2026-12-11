package ai.storyfork.content.worldclient.config

import ai.storyfork.content._common.helper.buildRestClient
import ai.storyfork.content._common.helper.validateHttpBaseUrl
import ai.storyfork.content._common.helper.validatePositiveDuration
import ai.storyfork.content.worldclient.HttpManuscriptBuildClient
import ai.storyfork.content.worldclient.HttpPublicWorldClient
import ai.storyfork.content.worldclient.HttpWorldStudioClient
import ai.storyfork.content.worldclient.ManuscriptBuildClient
import ai.storyfork.content.worldclient.PublicWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WorldPortProperties::class)
class WorldPortClientConfig {
    @Bean
    fun worldPortRestClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient = worldClient(builder, properties, token, properties.readTimeout)

    @Bean
    fun worldPortLongRestClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient = worldClient(builder, properties, token, properties.longReadTimeout)

    @Bean
    fun worldPortManuscriptRestClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient = worldClient(builder, properties, token, properties.manuscriptReadTimeout)

    @Bean
    fun worldStudioClient(
        worldPortRestClient: RestClient,
        worldPortLongRestClient: RestClient,
    ): WorldStudioClient = HttpWorldStudioClient(worldPortRestClient, worldPortLongRestClient)

    @Bean
    fun publicWorldClient(
        worldPortRestClient: RestClient,
        worldPortLongRestClient: RestClient,
    ): PublicWorldClient = HttpPublicWorldClient(worldPortRestClient, worldPortLongRestClient)

    @Bean
    fun manuscriptBuildClient(worldPortManuscriptRestClient: RestClient): ManuscriptBuildClient =
        HttpManuscriptBuildClient(worldPortManuscriptRestClient)

    private fun worldClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        token: String,
        readTimeout: java.time.Duration,
    ): RestClient {
        require(token.length >= 32 && token.none { it == '\r' || it == '\n' }) {
            "CONTENT_WORLD_SERVICE_TOKEN must contain at least 32 characters without line breaks"
        }
        validateHttpBaseUrl(properties.baseUrl, "app.world-port.base-url")
        validatePositiveDuration(properties.connectTimeout, "app.world-port.connect-timeout")
        validatePositiveDuration(readTimeout, "app.world-port.read-timeout")
        return buildRestClient(
            builder.clone().defaultHeader("X-Content-Service-Token", token),
            properties.baseUrl,
            properties.connectTimeout,
            readTimeout,
        )
    }
}
