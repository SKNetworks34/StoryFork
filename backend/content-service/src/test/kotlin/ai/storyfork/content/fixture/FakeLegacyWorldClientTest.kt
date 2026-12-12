package ai.storyfork.content.fixture

import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FakeLegacyWorldClientTest {
    @Test
    fun `publicRead returns only public settings visible at the episode`() {
        val fake = FakeLegacyWorldClient()
        val ctx = LegacyWorldContext(
            workId = "work", ownerId = "owner", title = "t", worldId = "work", mode = "own",
        )
        fun req(name: String, visibility: String, from: Int) =
            SettingRequest(0, SettingPayload(name = name, content = name, visibility = visibility, fromEpisode = from), "tok")
        fake.saveDraft(ctx, "new", req("visible", "public", 1))
        fake.saveDraft(ctx, "new", req("private", "private", 1))
        fake.saveDraft(ctx, "new", req("future", "public", 2))
        assertEquals(listOf("visible"), fake.publicRead(ctx, 1).documents.map { it.name })
        org.junit.jupiter.api.Assertions.assertThrows(ai.storyfork.content._common.exception.ContentFailure::class.java) {
            fake.publicRead(ctx.copy(readerEpisodeOk = false), 1)
        }
    }
}
