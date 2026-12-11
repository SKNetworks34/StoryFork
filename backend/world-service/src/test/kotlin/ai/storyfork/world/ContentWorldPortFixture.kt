package ai.storyfork.world

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID

/** Content world-port 대역. 고정 JSON만 답하고 X-World-Service-Token이 틀리면 401. */
class ContentWorldPortFixture(
    private val token: String = "world-service-test-token-at-least-32-chars",
    /** GET /sample-world-reservations 응답. null이면 404. */
    var sampleReservationsJson: String? = "[]",
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/internal/v1/world-port") { exchange ->
            try {
                if (exchange.requestHeaders.getFirst("X-World-Service-Token") != token) {
                    exchange.sendResponseHeaders(401, -1)
                    return@createContext
                }
                val path = exchange.requestURI.path.removePrefix("/internal/v1/world-port")
                val body = when {
                    path == "/world-links" || path.startsWith("/world-links") -> "{}"
                    // Content 장르 코드는 genre-NN. 그 외(romcom 등)는 비활성 → 공개 설정 422.
                    path.matches(Regex("/genres/genre-\\d+/active")) -> """{"active":true}"""
                    path.matches(Regex("/genres/[^/]+/active")) -> """{"active":false}"""
                    path == "/works/last-published" || path.startsWith("/works/last-published") -> "{}"
                    path == "/works/with-cover" || path.startsWith("/works/with-cover") -> "[]"
                    path == "/sample-world-reservations" && exchange.requestMethod == "GET" -> sampleReservationsJson
                    path == "/events" && exchange.requestMethod == "POST" ->
                        """{"id":"${UUID.randomUUID()}","created":true}"""
                    else -> null
                }
                if (body == null) {
                    exchange.sendResponseHeaders(404, -1)
                } else {
                    val bytes = body.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.write(bytes)
                }
            } finally {
                exchange.close()
            }
        }
        start()
    }

    val baseUrl: String = "http://127.0.0.1:${server.address.port}"

    override fun close() {
        server.stop(0)
    }
}
