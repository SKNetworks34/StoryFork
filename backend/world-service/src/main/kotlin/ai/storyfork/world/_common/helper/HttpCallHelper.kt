package ai.storyfork.world._common.helper

import java.net.SocketTimeoutException
import java.net.http.HttpTimeoutException
import java.util.concurrent.TimeoutException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

internal fun <T> executeHttpCall(
    onTimeout: (Throwable) -> RuntimeException,
    onUnavailable: (Throwable) -> RuntimeException,
    onUpstreamError: (RestClientResponseException) -> RuntimeException,
    onInvalidResponse: (RestClientException) -> RuntimeException,
    block: () -> T,
): T =
    try {
        block()
    } catch (exception: ResourceAccessException) {
        if (exception.hasTimeoutCause()) throw onTimeout(exception)
        throw onUnavailable(exception)
    } catch (exception: RestClientResponseException) {
        throw onUpstreamError(exception)
    } catch (exception: RestClientException) {
        throw onInvalidResponse(exception)
    }

private fun Throwable.hasTimeoutCause(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current is HttpTimeoutException || current is SocketTimeoutException || current is TimeoutException) {
            return true
        }
        current = current.cause
    }
    return false
}
