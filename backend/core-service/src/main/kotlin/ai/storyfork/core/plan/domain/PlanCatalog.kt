package ai.storyfork.core.plan.domain

/**
 * Free·Pro·Max 요금제 상수. MCP 분당·일 한도는 #12가 [ai.storyfork.core.plan.service.PlanSubscriptionService.currentPlan]과 함께 읽는다.
 * ponytail: 자동 갱신·일할 환불은 실제 PG 도입 때.
 */
object PlanCatalog {
    data class Plan(
        val code: String,
        val name: String,
        val priceKrw: Int,
        val credits: Int,
        val mcpPerMinute: Int,
        val mcpPerDay: Int,
        val rank: Int,
        /** 유료 구독만 credit_order 상품 코드. Free는 null. */
        val productCode: String?,
    )

    val ALL: List<Plan> = listOf(
        Plan("free", "Free", 0, 0, 10, 300, 0, null),
        Plan("pro", "Pro", 9_900, 1_100, 30, 3_000, 1, "plan-pro"),
        Plan("max", "Max", 29_900, 3_600, 60, 10_000, 2, "plan-max"),
    )

    fun find(code: String): Plan? = ALL.find { it.code == code }
    fun require(code: String): Plan = find(code) ?: error("unknown plan: $code")
}
