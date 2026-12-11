package ai.storyfork.world.controller

import ai.storyfork.world._common.exception.ContentExceptionHandler
import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.service.ManuscriptBuildSnapshot
import ai.storyfork.world.service.WorldCardImageService
import ai.storyfork.world.service.WorldCoverService
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.studio.repository.StudioWorldRepository
import java.security.Principal
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class WorldStudioExceptionHandlerPortTest {
    private val studios = mock(StudioWorldRepository::class.java)
    private val studio = mock(WorldStudioService::class.java)
    private lateinit var mvc: MockMvc
    private lateinit var studioMvc: MockMvc

    @BeforeEach fun setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
            InternalWorldStudioPortController(
                studio, studios, mock(WorldCoverService::class.java),
                mock(ai.storyfork.world.studio.repository.SettingCardDraftRepository::class.java),
                mock(ai.storyfork.world.service.InitialWorldAnalysisService::class.java),
                mock(ai.storyfork.world.service.InitialWorldApplicationService::class.java),
                mock(ai.storyfork.world.service.SampleWorldLinker::class.java),
            ),
        ).setControllerAdvice(WorldStudioExceptionHandler(), ContentExceptionHandler()).build()
        studioMvc = MockMvcBuilders.standaloneSetup(
            WorldStudioController(
                studio,
                mock(WorldCoverService::class.java),
                mock(WorkLinkClient::class.java),
                mock(WorldCardImageService::class.java),
                mock(ManuscriptBuildSnapshot::class.java),
            ),
        ).setControllerAdvice(WorldStudioExceptionHandler(), ContentExceptionHandler()).build()
    }

    @Test fun `content-port WorldNotFound becomes WORLD_NOT_FOUND`() {
        val id = UUID.randomUUID()
        `when`(studios.findById(id)).thenReturn(Optional.empty())
        mvc.perform(get("/internal/v1/content-port/world-studios/{id}/owner-subject", id))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("WORLD_NOT_FOUND"))
            .andExpect(jsonPath("$.detail").value("세계관을 찾을 수 없습니다."))
    }

    @Test fun `content-port ContentFailure keeps status and detail`() {
        `when`(studio.list(UUID.fromString("00000000-0000-0000-0000-000000000001")))
            .thenThrow(ContentFailure(422, "입력 길이·회차·필수 항목을 확인해 주세요."))
        mvc.perform(get("/internal/v1/content-port/world-studios")
            .param("subject", "00000000-0000-0000-0000-000000000001"))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.detail").value("입력 길이·회차·필수 항목을 확인해 주세요."))
    }

    @Test fun `invalid world id path returns Content binding body without code`() {
        studioMvc.perform(
            get("/api/v1/world-studios/not-a-uuid")
                .principal(Principal { "00000000-0000-0000-0000-000000000001" }),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().json("""{"detail":"요청 형식과 필수 항목을 확인해 주세요."}"""))
    }
}
