package ai.storyfork.core.plan.config

import ai.storyfork.core.plan.entity.MemberPlanEntity
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.context.annotation.Configuration
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 요금제 Entity·Repository를 Auth와 같은 persistence unit에 등록한다. */
@Configuration(proxyBeanMethods = false)
@EntityScan(basePackageClasses = [MemberPlanEntity::class])
@EnableJpaRepositories(basePackages = ["ai.storyfork.core.plan.repository"])
class PlanPersistenceConfig
