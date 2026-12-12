package ai.storyfork.world.attachment

import ai.storyfork.world.attachment.client.AttachmentStorageClient
import java.net.URI
import java.time.Duration
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client

/** WorldStudio 표지·카드 이미지용 MinIO/S3만 연다. 첨부 JPA·Flyway는 Content에 둔다(D10). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AttachmentProperties::class)
class AttachmentConfig {
    @Bean(destroyMethod = "close")
    fun attachmentS3Client(properties: AttachmentProperties): S3Client {
        require(properties.bucket.matches(Regex("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"))) { "A private attachment bucket is required" }
        val builder = S3Client.builder().region(Region.of(properties.region))
            .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(2)).socketTimeout(Duration.ofSeconds(10)))
            .overrideConfiguration { it.apiCallTimeout(Duration.ofSeconds(20)).apiCallAttemptTimeout(Duration.ofSeconds(12)) }
        if (properties.endpoint.isNotBlank()) {
            val uri = URI.create(properties.endpoint)
            require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.path in listOf("", "/")) { "Invalid attachment endpoint" }
            require(uri.scheme == "https" || uri.host in setOf("127.0.0.1", "localhost", "minio")) { "HTTP attachment endpoint is local-only" }
            builder.endpointOverride(uri).forcePathStyle(true)
        }
        return builder.build()
    }

    @Bean
    fun attachmentStorageClient(s3: S3Client, properties: AttachmentProperties) = AttachmentStorageClient(s3, properties.bucket)
        .also { if (properties.endpoint.isNotBlank()) it.ensureBucket() }
}
