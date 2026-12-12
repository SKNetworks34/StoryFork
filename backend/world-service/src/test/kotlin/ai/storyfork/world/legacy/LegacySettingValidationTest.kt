package ai.storyfork.world.legacy

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.legacy.domain.Setting
import ai.storyfork.world.legacy.domain.validateSetting
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** 이관 전 DB 제약(같은 작품 안 역순 범위 거부)을 대신하는 World 저장 검증(L-d). 다른 작품 회차는 soft 참조라 문맥에서 거른다. */
class LegacySettingValidationTest {
    private fun ranged(from: Int, to: Int?) = Setting(name = "범위", content = "내용", fromEpisode = from, toEpisode = to)

    @Test fun `a reversed or non-positive episode range is rejected before saving`() {
        for (bad in listOf(ranged(2, 1), ranged(0, null), ranged(3, 2))) {
            assertEquals(422, assertThrows(ContentFailure::class.java) { validateSetting(bad) }.status)
        }
        validateSetting(ranged(1, 1))
        validateSetting(ranged(1, null))
    }
}
