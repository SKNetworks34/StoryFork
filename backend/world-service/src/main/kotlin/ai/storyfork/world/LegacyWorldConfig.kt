package ai.storyfork.world

import ai.storyfork.world.legacy.entity.WorldEntity
import jakarta.persistence.EntityManagerFactory
import javax.sql.DataSource
import org.flywaydb.core.Flyway
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.transaction.support.TransactionTemplate

/**
 * 옛 설정집(worldlegacy 스키마). WorldStudio와 같이 빈 전용 스키마에서 이력을 시작해 baseline이 필요 없다.
 * 이력 표 world_legacy_schema_history. World 전용 DB 안에서 WorldStudio와 같은 DataSource·별도 EMF(#71).
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
    basePackages = ["ai.storyfork.world.legacy.repository"],
    entityManagerFactoryRef = "legacyWorldEntityManagerFactory",
    transactionManagerRef = "legacyWorldTransactionManager",
)
class LegacyWorldConfig {
    @Bean
    fun legacyWorldEntityManagerFactory(source: DataSource): LocalContainerEntityManagerFactoryBean {
        Flyway.configure()
            .dataSource(source)
            .locations("classpath:db/migration/world")
            .schemas("worldlegacy")
            .defaultSchema("worldlegacy")
            .table("world_legacy_schema_history")
            .cleanDisabled(true)
            .baselineOnMigrate(false)
            .baselineVersion("0")
            .validateOnMigrate(true)
            .load()
            .migrate()
        return LocalContainerEntityManagerFactoryBean().apply {
            dataSource = source
            persistenceUnitName = "legacyWorld"
            setPackagesToScan(WorldEntity::class.java.packageName)
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(
                mapOf(
                    "hibernate.hbm2ddl.auto" to "validate",
                    "hibernate.jdbc.time_zone" to "UTC",
                    "hibernate.default_schema" to "worldlegacy",
                ),
            )
        }
    }

    @Bean
    fun legacyWorldTransactionManager(
        @Qualifier("legacyWorldEntityManagerFactory") factory: EntityManagerFactory,
    ) = JpaTransactionManager(factory)

    @Bean
    fun legacyWorldTransactions(
        @Qualifier("legacyWorldTransactionManager") manager: JpaTransactionManager,
    ) = TransactionTemplate(manager)

    @Bean
    fun legacyWorldEntityManager(
        @Qualifier("legacyWorldEntityManagerFactory") factory: EntityManagerFactory,
    ): jakarta.persistence.EntityManager =
        org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(factory)
}
