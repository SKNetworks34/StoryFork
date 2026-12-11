package ai.storyfork.content.proposal.client.dto
import ai.storyfork.content.context.service.dto.StoryContextResponse
import java.math.BigDecimal

data class GenerationPayload(
    val context: StoryContextResponse, val prompt: String,
    val creditLimit: BigDecimal? = null, val creditReservationId: String? = null,
)
