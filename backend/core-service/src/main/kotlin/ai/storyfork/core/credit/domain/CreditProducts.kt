package ai.storyfork.core.credit.domain

/** 모의 결제 충전 상품(코드 상수). 운영 편집은 범위 밖. */
object CreditProducts {
    data class Product(val code: String, val priceKrw: Int, val credits: Int)

    val ALL: List<Product> = listOf(
        Product("credit-100", 1_000, 100),
        Product("credit-550", 5_000, 550),
        Product("credit-1200", 10_000, 1_200),
    )

    fun find(code: String): Product? = ALL.find { it.code == code }
}
