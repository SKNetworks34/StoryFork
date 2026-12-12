package ai.storyfork.content.worldclient.config

import ai.storyfork.content._common.helper.buildRestClient
import ai.storyfork.content._common.helper.validateHttpBaseUrl
import ai.storyfork.content._common.helper.validatePositiveDuration
import ai.storyfork.content.auth.config.operatorReading
import ai.storyfork.content.worldclient.HttpLegacyWorldClient
import ai.storyfork.content.worldclient.HttpManuscriptBuildClient
import ai.storyfork.content.worldclient.HttpPublicWorldClient
import ai.storyfork.content.worldclient.HttpWorldStudioClient
import ai.storyfork.content.worldclient.LegacyWorldClient
import ai.storyfork.content.worldclient.ManuscriptBuildClient
import ai.storyfork.content.worldclient.PublicWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpRequest
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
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
    fun worldPortAnalyzeRestClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient = worldClient(builder, properties, token, properties.analyzeReadTimeout)

    @Bean
    fun worldPortManuscriptRestClient(
        builder: RestClient.Builder,
        properties: WorldPortProperties,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): RestClient = worldClient(builder, properties, token, properties.manuscriptReadTimeout)

    @Bean
    @ConditionalOnMissingBean(WorldStudioClient::class)
    fun worldStudioClient(
        worldPortRestClient: RestClient,
        worldPortLongRestClient: RestClient,
        worldPortAnalyzeRestClient: RestClient,
    ): WorldStudioClient = HttpWorldStudioClient(worldPortRestClient, worldPortLongRestClient, worldPortAnalyzeRestClient)

    @Bean
    @ConditionalOnMissingBean(PublicWorldClient::class)
    fun publicWorldClient(
        worldPortRestClient: RestClient,
        worldPortLongRestClient: RestClient,
    ): PublicWorldClient = HttpPublicWorldClient(worldPortRestClient, worldPortLongRestClient)

    @Bean
    @ConditionalOnMissingBean(ManuscriptBuildClient::class)
    fun manuscriptBuildClient(worldPortManuscriptRestClient: RestClient): ManuscriptBuildClient =
        HttpManuscriptBuildClient(worldPortManuscriptRestClient)

    @Bean
    @ConditionalOnMissingBean(LegacyWorldClient::class)
    fun legacyWorldClient(worldPortRestClient: RestClient): LegacyWorldClient =
        HttpLegacyWorldClient(worldPortRestClient)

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
            builder.clone()
                .defaultHeader("X-Content-Service-Token", token)
                .requestInterceptor(OperatorReadingInterceptor),
            properties.baseUrl,
            properties.connectTimeout,
            readTimeout,
        )
    }
}

/** GET·HEAD 운영자 열람이면 World content-port가 소유자 확인을 통과하도록 헤더를 붙인다. */
private object OperatorReadingInterceptor : ClientHttpRequestInterceptor {
    override fun intercept(request: HttpRequest, body: ByteArray, execution: ClientHttpRequestExecution) =
        execution.execute(request.also {
            if (operatorReading()) it.headers.set("X-Operator-Reading", "true")
        }, body)
}
