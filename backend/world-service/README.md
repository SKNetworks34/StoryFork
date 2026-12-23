# STORYFORK World Service

세계관(WorldStudio·옛 설정집) 전용 백엔드 골격이다. 업무 API·SQL 이관은 다음 단계에서 한다.

| 항목 | 내용 |
|---|---|
| 패키지 | `ai.storyfork.world`, 진입점 `WorldServiceApplication` |
| 런타임 | JDK 21·Kotlin 2.4.10·Spring Boot 4.1.0, 기본 bind `127.0.0.1:8083` |
| 헬스 | `GET /api/v1/health` |
| 인증 | Core `POST /internal/v1/auth/verify` + `X-World-Service-Token` / `WORLD_SERVICE_TOKEN` |
| MCP | `/mcp`(Stateless, 내부 전용): 세계관 도구 18개. 사용자 JWT만 받고 API Key는 거절. [계약](../../docs/design/world-service-extraction-contract.md#world-mcp-도구--dec-72) |
| 저장 | Content와 같은 `DATABASE_*`·`NEO4J_*`(Flyway는 아직 비활성) |

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew unitTest --no-daemon
```
