package ai.storyfork.content.worldclient

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P2-4(#28): Content↔World 포트 경계를 main 소스 import로 고정한다.
 * Spring·가짜 클라이언트 없이 파일의 `import` 줄만 본다.
 */
class WorldPortBoundaryTest {
    private val main = Path.of("src/main/kotlin")
    private val content = main.resolve("ai/storyfork/content")
    private val world = content.resolve("world")

    /** 규칙 A 허용: 파일 경로(src/main/kotlin 기준) + import FQN. */
    private val allowA =
        setOf(
            // Local 어댑터 — 현 서비스 위임(프로세스 분리 전)
            "ai/storyfork/content/worldclient/LocalManuscriptBuildClient.kt" to
                "ai.storyfork.content.world.service.ManuscriptBuildService",
            "ai/storyfork/content/worldclient/LocalPublicWorldClient.kt" to
                "ai.storyfork.content.world.service.PublicWorldService",
            "ai/storyfork/content/worldclient/LocalWorldStudioClient.kt" to
                "ai.storyfork.content.world.service.WorldCoverService",
            "ai/storyfork/content/worldclient/LocalWorldStudioClient.kt" to
                "ai.storyfork.content.world.service.WorldStudioService",
            // P2-3(#27)에서 제거 — MCP가 Studio/Public 클라이언트만 쓰도록 정리
            "ai/storyfork/content/mcp/WorldStudioMcpTools.kt" to
                "ai.storyfork.content.world.service.PublicWorldService",
            "ai/storyfork/content/mcp/WorldStudioMcpTools.kt" to
                "ai.storyfork.content.world.service.WorldStudioService",
            // 용량 집계가 옛 설정 문서를 아직 직접 읽음(이관 시 World usage API)
            "ai/storyfork/content/storage/service/StorageUsageService.kt" to
                "ai.storyfork.content.world.repository.SettingDocumentRepository",
            // 작품 서비스가 옛 world.repository를 아직 직접 씀
            "ai/storyfork/content/work/service/WorkService.kt" to
                "ai.storyfork.content.world.repository.*",
        )

    /** 규칙 B 허용: Local*는 스캔에서 제외. 여기엔 그 밖 잔여만. */
    private val allowB =
        setOf(
            // 옛 설정집 WorldService가 work 리포를 직접 씀(이관 때 동반 이동)
            "ai/storyfork/content/world/service/WorldService.kt" to
                "ai.storyfork.content.work.repository.*",
        )

    private val forbiddenA =
        listOf(
            "ai.storyfork.content.world.service.WorldStudioService",
            "ai.storyfork.content.world.service.PublicWorldService",
            "ai.storyfork.content.world.service.WorldCoverService",
            "ai.storyfork.content.world.service.ManuscriptBuildService",
        )
    private val repoA = "ai.storyfork.content.world.repository."

    private val forbiddenB =
        listOf(
            "ai.storyfork.content.work.service.WorkWorldService",
            "ai.storyfork.content.work.service.WorkAccessService",
            "ai.storyfork.content.work.repository.WorkRepository",
            "ai.storyfork.content.publication.service.PublicationService",
            "ai.storyfork.content.episode.service.EpisodeService",
            "ai.storyfork.content.work.repository.GenreRepository",
            "ai.storyfork.content.interest.repository.ContentEventOutboxRepository",
        )

    @Test
    fun `rule A — outside world must not import studio services or world repositories`() {
        val found = mutableSetOf<Pair<String, String>>()
        for (path in kotlinFiles(content).filter { !it.startsWith(world) }) {
            val file = path.relativeTo(main).toString()
            for (imp in imports(path)) {
                if (imp in forbiddenA || imp.startsWith(repoA)) found += file to imp
            }
        }
        assertBoundary(found, allowA, "A")
    }

    @Test
    fun `rule B — inside world must not import content work ports (except Local adapters)`() {
        val found = mutableSetOf<Pair<String, String>>()
        for (path in kotlinFiles(world).filter { !isLocalClient(it) }) {
            val file = path.relativeTo(main).toString()
            for (imp in imports(path)) {
                if (matchesB(imp)) found += file to imp
            }
        }
        assertBoundary(found, allowB, "B")
    }

    private fun matchesB(imp: String): Boolean {
        if (imp in forbiddenB) return true
        if (!imp.endsWith(".*")) return false
        val pkg = imp.removeSuffix(".*")
        return forbiddenB.any { it.substringBeforeLast('.') == pkg }
    }

    private fun assertBoundary(found: Set<Pair<String, String>>, allow: Set<Pair<String, String>>, rule: String) {
        val violations = (found - allow).sortedWith(compareBy({ it.first }, { it.second }))
        val stale = (allow - found).sortedWith(compareBy({ it.first }, { it.second }))
        assertTrue(
            violations.isEmpty() && stale.isEmpty(),
            buildString {
                append("rule $rule")
                if (violations.isNotEmpty()) {
                    append(" violations: ")
                    append(violations.joinToString { "${it.first}:${it.second}" })
                }
                if (stale.isNotEmpty()) {
                    if (violations.isNotEmpty()) append("; ")
                    append("stale allowlist: ")
                    append(stale.joinToString { "${it.first}:${it.second}" })
                }
            },
        )
    }

    private fun isLocalClient(path: Path): Boolean {
        val rel = path.relativeTo(world).toString()
        return rel.startsWith("client/") &&
            path.fileName.toString().startsWith("Local") &&
            path.fileName.toString().endsWith(".kt")
    }

    private fun kotlinFiles(root: Path): Sequence<Path> =
        root.walk().filter { it.isRegularFile() && it.fileName.toString().endsWith(".kt") }

    private fun imports(path: Path): List<String> =
        Files.readAllLines(path).mapNotNull { line ->
            val t = line.trim()
            if (t.startsWith("import ")) t.removePrefix("import ").trim() else null
        }
}
