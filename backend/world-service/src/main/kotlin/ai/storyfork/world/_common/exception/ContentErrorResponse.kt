package ai.storyfork.world._common.exception

import com.fasterxml.jackson.annotation.JsonInclude

@JsonInclude(JsonInclude.Include.NON_NULL)
data class ContentErrorResponse(val detail: String, val code: String? = null)
