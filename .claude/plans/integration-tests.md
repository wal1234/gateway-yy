# 集成测试方案：Testcontainers 真实基础设施

## 目标
为单元测试覆盖不到、需要真实基础设施的设计章节补齐集成测试，验证网关与 Nacos/Redis/Sentinel 的真实交互。

## 前置：依赖与配置
1. **pom.xml 新增 test 依赖**：
   - `org.testcontainers:testcontainers`（BOM `1.19.7` 已在 .m2，core jar 在线拉取）
   - `org.testcontainers:junit-jupiter`
   - 不引入 nacos/redis 专用 testcontainers 模块——Nacos 用通用 `GenericContainer`（官方无 Nacos TC 模块），Redis 直接用 `org.testcontainers:redis` 或 `GenericContainer`。
   - 版本由 `spring-boot-dependencies` BOM 管理 testcontainers？否——BOM 不含 testcontainers，需在 `<properties>` 显式声明 `testcontainers.version=1.19.7`。
2. **新增 test profile** `src/test/resources/application-it.yml`：把 `NACOS_ADDR`/`REDIS_HOST`/`SENTINEL_DASHBOARD` 指向 Testcontainer 暴露的动态端口，由测试用 `@DynamicPropertySource` 注入。
3. **禁用 bootstrap.yml 的 import-check**：it profile 设 `spring.cloud.nacos.config.import-check.enabled=false`，避免容器未就绪时启动期硬失败；或由 `@DynamicPropertySource` 注入真实 Nacos 地址后正常加载。

## 测试类设计（每类一个真实场景）

### 1. `DynamicRouteIT`（设计 §3.1 动态路由热更新）
- **容器**：Nacos `nacos/nacos-server:v2.3.2`（GenericContainer，等 healthcheck）。
- **场景**：
  - 测试用 `NacosFactory.createConfigService` 连接容器，`publishConfig("gateway-routes.json", "GATEWAY_GROUP", <JSON>)` 下发一条 `lb://user-service` 动态路由。
  - 断言网关 `RouteLocator.getRoutes()` 出现该动态路由 id（`DynamicRouteListener` 的 `getConfigAndSignListener` 已在启动期拉取 + 监听变更）。
  - 再次 `publishConfig` 改写/删除路由，断言路由表相应更新（验证 §3.1 热更新无需重启）。
- **价值**：验证 D2 修复（初始加载）+ 烟囱式 Nacos 监听。

### 2. `RedisRateLimiterIT`（设计 §4.2 Redis 令牌桶限流）
- **容器**：Redis `redis:7.2-alpine`。
- **场景**：构造一个低容量桶（replenishRate=1, burstCapacity=2），对同一 `key-resolver` 快速发 5 次请求，断言前 2 次允许、后续 `isAllowed` 返回 `allowed=false`（429）。
- **实现**：直接对 `RedisRateLimiter` Bean 调 `isAllowed(routeId, id)`，避免起下游服务；验证 Spring 内置 Lua 原子脚本真实生效。
- **价值**：验证设计 §4.2「Redis Lua 原子脚本」意图（虽 token_bucket.lua 未接入，但内置脚本等价）。

### 3. `GatewayFilterChainIT`（设计 §2.3 过滤器链顺序 + §7.2 CORS + §6.3 降级 + 附录错误响应）
- **容器**：Nacos（注册一个 mock 下游服务）+ Redis。起一个 mock 后端 HTTP 服务（Netty/`MockWebServer` 或简单 `HttpServer`）注册为 `user-service`，让 `lb://user-service` 路由能转发。
- **场景**（用 `WebTestClient` 打网关）：
  - **401**：无 Token 访问受保护路由 -> 401 MISSING_TOKEN，统一 JSON。
  - **403**：把客户端 IP 写入 Redis 黑名单 -> 403 IP_FORBIDDEN。
  - **CORS 预检**：OPTIONS + `Origin: https://www.example.com` -> 200 + `Access-Control-Allow-Origin`。
  - **404**：访问无匹配路由 -> 404 NOT_FOUND（验证 `GatewayErrorWebExceptionHandler`）。
  - **转发成功**：带有效 JWT 访问 `/api/user/**` -> 下游收到 `X-User-Id` 头。
- **价值**：端到端验证过滤器链顺序（IP→JWT→限流→Sentinel）、CORS、错误响应。

### 4. `SentinelCircuitBreakerIT`（设计 §6.2 熔断）— *可选/较重*
- **场景**：`order-service` 下游持续 500/慢，触发 `SentinelCircuitBreakerConfig` 的异常比例规则，断言若干请求后返回 503 SERVICE_DEGRADED。
- **风险**：Sentinel 统计窗口需精确控制，易 flaky；列为可选，其余 3 个为必做。

## 关键技术细节
- **Nacos 容器就绪**：用 `GenericContainer` + `waitingFor(Wait.forHttp("/nacos/v1/console/health/readiness").forPort(8848))`。
- **端口注入**：`@DynamicPropertySource static void(DynamicPropertyRegistry r)` 注入 `spring.cloud.nacos.discovery.server-addr`、`spring.data.redis.host/port`，覆盖 bootstrap 默认。
- **JWT 生成**：复用 `JwtUtil` Bean（it profile 注入 ≥64 字节密钥），生成有效 token 供转发测试。
- **mock 下游**：用 JDK `com.sun.net.httpserver.HttpServer` 起一个轻量服务，`registerInstance("user-service", host, port)` 到 Nacos。
- **测试 profile**：`@ActiveProfiles("it")` + `@SpringBootTest(webEnvironment=RANDOM_PORT)`。
- **隔离**：用 `@Testcontainers` + `@Container`，每类容器实例；Nacos 跨类共享用 `@Container static` + 单例。

## 交付物
- `pom.xml`：testcontainers 依赖 + 版本属性。
- `src/test/resources/application-it.yml`：it profile。
- `src/test/java/org/example/gateway/it/DynamicRouteIT.java`
- `src/test/java/org/example/gateway/it/RedisRateLimiterIT.java`
- `src/test/java/org/example/gateway/it/GatewayFilterChainIT.java`
- `docs/TEST_CASES.md`：补充「集成测试」章节，更新「未覆盖」表。

## 验证方式（用户侧）
```bash
# 1. 先启动 Docker Desktop（Windows GUI，确保 WSL 集成开启）
# 2. 仅跑集成测试（首次会拉镜像，较慢）
mvn test -Dtest='*IT' -DfailIfNoTests=false
# 3. 或全部
mvn test
```
- 首次运行 Testcontainers 会从 Docker Hub 拉取 `nacos/nacos-server:v2.3.2`、`redis:7.2-alpine` 镜像（数百 MB，需联网+Docker）。
- 我**无法在此环境运行**这些测试（Docker Desktop 未启动）；代码将基于已验证的 API 编写，但 pass/fail 需用户在本地确认。

## 局限与诚实声明
- Testcontainers 套件**我无法当场跑**（无 Docker 守护进程）。我会确保 API 正确、镜像与 docker-compose 一致，但实际通过情况须你启 Docker 后验证。
- 单元测试（43 个）保持不变、继续作为快速反馈层。
- 若镜像拉取慢/flaky，IT 可能需要重试或加 `@RetryingTest`。
