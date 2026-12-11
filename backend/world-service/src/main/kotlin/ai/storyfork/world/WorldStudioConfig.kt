package ai.storyfork.world

import ai.storyfork.world.studio.entity.StudioWorld
import jakarta.persistence.EntityManagerFactory
import javax.sql.DataSource
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import com.zaxxer.hikari.HikariDataSource
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.TransactionTemplate

/**
 * WorldStudio JPA(validate).
 * P3-2a: Flyway는 끈다(`spring.flyway.enabled=false`). Content가 아직 `world_studio_schema_history`를 migrate한다.
 * P3-2b에서 world-service가 migrate를 가져간다.
 */
@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
@EnableJpaRepositories(
    basePackages = ["ai.storyfork.world.studio.repository"],
    entityManagerFactoryRef = "worldStudioEntityManagerFactory",
    transactionManagerRef = "worldStudioTransactionManager",
)
class WorldStudioConfig {
    @Bean
    @Primary
    fun dataSource(
        @Value("\${DATABASE_URL}") url: String,
        @Value("\${DATABASE_USER}") user: String,
        @Value("\${DATABASE_PASSWORD}") password: String,
    ): DataSource {
        require(url.startsWith("jdbc:postgresql:")) { "WorldStudio requires PostgreSQL" }
        return DataSourceBuilder.create().type(HikariDataSource::class.java)
            .url(url).username(user).password(password).build()
    }

    @Bean
    @Primary
    fun worldStudioEntityManagerFactory(source: DataSource): LocalContainerEntityManagerFactoryBean =
        LocalContainerEntityManagerFactoryBean().apply {
            dataSource = source
            persistenceUnitName = "worldstudio"
            setPackagesToScan(StudioWorld::class.java.packageName)
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(
                mapOf(
                    "hibernate.hbm2ddl.auto" to "validate",
                    "hibernate.jdbc.time_zone" to "UTC",
                    "hibernate.default_schema" to "worldstudio",
                ),
            )
        }

    @Bean
    @Primary
    fun worldStudioTransactionManager(
        @Qualifier("worldStudioEntityManagerFactory") factory: EntityManagerFactory,
    ) = JpaTransactionManager(factory)

    @Bean
    fun worldStudioTransactions(
        @Qualifier("worldStudioTransactionManager") manager: JpaTransactionManager,
    ) = TransactionTemplate(manager)

    @Bean
    fun worldStudioEntityManager(
        @Qualifier("worldStudioEntityManagerFactory") factory: EntityManagerFactory,
    ): jakarta.persistence.EntityManager =
        org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(factory)
}
