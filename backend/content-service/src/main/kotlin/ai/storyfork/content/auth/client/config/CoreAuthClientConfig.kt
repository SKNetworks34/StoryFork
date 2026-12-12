package ai.storyfork.content.auth.client.config

import ai.storyfork.content._common.helper.buildRestClient
import ai.storyfork.content.auth.client.CoreAuthClient
import ai.storyfork.content.auth.client.CoreMcpRateLimitClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CoreAuthClientProperties::class)
class CoreAuthClientConfig {
    private fun contentCoreClient(builder: RestClient.Builder, properties: CoreAuthClientProperties, serviceToken: String): RestClient {
        require(serviceToken.length >= 32 && serviceToken.none { it == '\r' || it == '\n' }) {
            "CONTENT_CORE_AUTH_TOKEN must contain at least 32 characters without line breaks"
        }
        return buildRestClient(builder.defaultHeader("X-Content-Service-Token", serviceToken)
            .defaultStatusHandler({ it.is3xxRedirection }, { _, _ ->
                throw org.springframework.web.client.RestClientException("Unexpected verification redirect")
            }),
            properties.baseUrl, properties.connectTimeout, properties.readTimeout)
    }

    @Bean
    fun coreAuthClient(builder: RestClient.Builder, properties: CoreAuthClientProperties,
        @Value("\${CONTENT_CORE_AUTH_TOKEN:}") serviceToken: String): CoreAuthClient {
        val client = contentCoreClient(builder, properties, serviceToken)
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(CoreAuthClient::class.java)
    }

    @Bean
    fun coreMcpRateLimitClient(builder: RestClient.Builder, properties: CoreAuthClientProperties,
        @Value("\${CONTENT_CORE_AUTH_TOKEN:}") serviceToken: String): CoreMcpRateLimitClient {
        val client = contentCoreClient(builder, properties, serviceToken)
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(CoreMcpRateLimitClient::class.java)
    }
}
