package ai.storyfork.core.credit.domain

/** 크레딧 지급 종류. 가입 체험·보상·이벤트·운영자 지급(DEC-57)·모의 결제 구매(DEC-67). */
enum class CreditKind(val code: String) {
    SIGNUP_TRIAL("signup-trial"),
    REWARD("reward"),
    EVENT("event"),
    OPERATOR("operator"),
    PURCHASE("purchase"),
}
