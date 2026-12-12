package ai.storyfork.content.fixture

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FakeLegacyWorldClientTest {
    private val ctx = LegacyWorldContext(workId = "work", ownerId = "owner", title = "t", worldId = "work", mode = "own", episodeIds = mapOf(1 to "e1", 2 to "e2"))

    private fun FakeLegacyWorldClient.saved(name: String, visibility: String, from: Int, to: Int? = null) {
        val world = read(ctx)
        val draft = saveDraft(ctx, "new", SettingRequest(world.revision, SettingPayload(name = name, content = name, visibility = visibility, fromEpisode = from, toEpisode = to), world.sourceToken))
        commit(ctx, draft.response.draft!!.id, draft.response.revision)
    }

    @Test
    fun `publicRead returns only public settings visible at the episode`() {
        val fake = FakeLegacyWorldClient()
        fake.saved("visible", "public", 1)
        fake.saved("private", "private", 1)
        fake.saved("future", "public", 2)
        assertEquals(listOf("visible"), fake.publicRead(ctx, 1).documents.map { it.name })
        assertThrows(ContentFailure::class.java) { fake.publicRead(ctx.copy(readerEpisodeOk = false), 1) }
    }

    /** World persist와 같이, 이 작품에 없는 회차를 범위로 저장하면 409다(N2를 Content IT에서 드러낸다). */
    @Test
    fun `committing a range outside the work episodes is a conflict`() {
        val fake = FakeLegacyWorldClient()
        assertEquals(409, assertThrows(ContentFailure::class.java) { fake.saved("far", "public", 1, to = 3) }.status)
        assertEquals(true, fake.read(ctx).drafts.isNotEmpty())
    }
}
