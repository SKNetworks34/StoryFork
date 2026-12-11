package ai.storyfork.world

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication(excludeName = [
    "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
])
class WorldServiceApplication

fun main(args: Array<String>) {
    runApplication<WorldServiceApplication>(*args)
}
