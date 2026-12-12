package ai.storyfork.core.plan.repository

import ai.storyfork.core.plan.entity.MemberPlanEntity
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface MemberPlanRepository : JpaRepository<MemberPlanEntity, UUID>
