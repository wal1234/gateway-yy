# 测试案例矩阵（设计文档 -> 单元测试 + 集成测试）

本仓库测试分两层：

- **单元测试**（`src/test/java/.../*Test.java`）：JUnit 5 + Mockito + MockServerWebExchange，
  快速反馈，不依赖外部基础设施。运行 `mvn test`（surefire，已排除 `*IT`）。
- **集成测试**（`src/test/java/org/example/gateway/it/*IT.java`）：Testcontainers 启动真实
  Nacos + Redis 容器，验证与外部组件的真实交互。运行 `mvn verify`（failsafe）。
  **前置：Docker 守护进程运行中**（首次会拉取 `nacos/nacos-server:v2.3.2`、`redis:7.2-alpine` 镜像）。

```bash
mvn test          # 仅单元测试（44 个，无需 Docker）
mvn verify        # 单元 + 集成测试（需 Docker）
mvn failsafe:integration-test -Dit.test=RedisRateLimiterIT   # 单跑某个 IT
```

> 单元测试依赖（`spring-boot-starter-test`、`reactor-test`、`jjwt-impl`）需联网下载；
> 集成测试额外需 `testcontainers` + Docker。

## 设计章节 -> 单元测试类映射

| 设计章节 | 测试类 | 关键用例 |
| --- | --- | --- |
| §5.1 / §5.4 JWT | `JwtUtilTest` | Access Token 签发->解析往返；claims 齐全；Refresh Token 最小声明；过期抛 `ExpiredJwtException`；签名被篡改抛 `SignatureException`；密钥 < 64B 抛 `IllegalStateException` |
| §5.5 Token 黑名单 | `TokenBlacklistServiceTest` | jti 在黑名单->true；不在->false；jti 空->false 且不查 Redis；revoke 以剩余 TTL 写入 |
| §5.3 JWT 鉴权过滤器 | `JwtAuthGlobalFilterTest` | 白名单放行；缺 Token->401 MISSING；过期->401 EXPIRED；非法->401 INVALID；吊销->401 REVOKED；有效->注入 `X-User-Id/Name/Roles/Permissions` 并转发；伪造的 `X-User-*` 受信头先剥离再注入（防绕过鉴权） |
| §7.1 IP 黑名单 | `IpBlackListFilterTest` | refresh 从 Redis 拉取填充缓存；命中->403 IP_FORBIDDEN 且不转发；未命中->放行；刷新异常保留旧缓存 |
| §7.1 客户端 IP 解析 | `ClientIpResolverTest` | XFF 首段 > X-Real-IP > remoteAddress > "unknown" 优先级 |
| §2.2 / §9.1 请求日志 | `RequestLogFilterTest` | 生成 traceId + startTime + clientIp 属性；注入下游 `X-Trace-Id`；转发 |
| §7.3 安全响应头 | `SecurityHeaderFilterTest` | 注入 nosniff / HSTS / CSP / X-Frame-Options / Referrer-Policy；移除 `Server` / `X-Powered-By` |
| §4.3 / §4.5 限流 Key | `RateLimiterConfigTest` | global / route / ip / api 维度 key 正确；user 维度优先 X-User-Id，缺失回退 IP |
| §6.2 熔断规则 | `SentinelCircuitBreakerConfigTest` | init 加载 order-service 两条规则（慢调用比例 0.6/500ms、异常比例 0.5）参数正确 |
| §6.3 降级响应 | `GatewayBlockRequestHandlerTest` | `DegradeException`->503 SERVICE_DEGRADED；`FlowException`->429 RATE_LIMITED |
| 附录 统一响应 | `GatewayErrorWebExceptionHandlerTest` | `NotFoundException`->404；`TimeoutException`->504；RSE 5xx->502、504->504、4xx 透传；未知->502 兜底；已提交不二次写入 |
| 附录 统一响应 | `ResponseUtilTest` | writeError 产出含 code/message/error/traceId/timestamp 的 JSON；traceId 自动从 exchange 属性回退 |

## gateway-context-sdk 单元测试

SDK（独立 Maven 模块 `gateway-context-sdk/`）解析网关注入的 `X-User-*` header 放入下游业务上下文。
共 11 个单元测试，运行 `mvn -f gateway-context-sdk/pom.xml test`，使用方式见 [`docs/CONTEXT.md`](CONTEXT.md)。

| 测试类 | 关键用例 |
| --- | --- |
| `UserContextResolverTest` | header 解析填充全字段；roles/permissions 逗号拆分+trim+过滤空串；缺失返回空默认值；非法 userId 为 null；null 头值兜底 |
| `UserContextServletFilterTest` | 请求期间 `ThreadLocal` 有值、`finally` 后清空；`chain` 抛异常仍清理（防串号）；非 HTTP 请求直接放行 |
| `UserContextWebFilterTest` | exchange 属性 + Reactor Context 传播（经 `current()` 取回）；缺失 header 返回空上下文；不改写原请求 header |

## 设计章节 -> 集成测试类映射

集成测试位于 `src/test/java/org/example/gateway/it/`，使用 **Testcontainers** 启动真实 Nacos + Redis 容器，
覆盖单元测试无法验证的「与外部组件真实交互」场景。共享容器与端口注入封装在 `InfraContainers`，
各 IT 类经 `@DynamicPropertySource` 复用；测试期固定配置（JWT 密钥、低容量限流桶、禁用 import-check）见
`application-it.yml`。

| 设计章节 | 集成测试类 | 容器 / 基础设施 | 关键用例 |
| --- | --- | --- | --- |
| §3.1 动态路由热更新 | `DynamicRouteIT` | Nacos | 启动期加载 Nacos 初始 `gateway-routes.json`（修正 #13）；`publishConfig` 变更后路由表热更新出现新 routeId，无需重启 |
| §4.2 Redis 令牌桶 | `RedisRateLimiterIT` | Redis | 真实 Redis 上 SCG 内置 `RedisRateLimiter` 原子脚本生效：低容量桶（replenishRate=1/s、burstCapacity=2）前 2 次允许、第 3 次 `allowed=false`（429） |
| §2.3 / §5.3 / §7.1 / §7.2 / 附录 | `GatewayFilterChainIT` | Nacos + Redis + 宿主机 mock 下游 | 无 Token->401 MISSING_TOKEN；IP 命中 Redis 黑名单->403 IP_FORBIDDEN；CORS 预检->200+Allow-Origin；无匹配路由->404 NOT_FOUND；有效 JWT 转发下游收到 `X-User-Id`（mock 下游经 Nacos 注册） |

> `SentinelCircuitBreakerIT`（§6.2 熔断）因需精确触发统计窗口、易 flaky，列为可选未实现，归入手工冒烟（见下）。

## 测试策略说明

### 单元测试

- **Mock 化依赖**：外部组件（`JwtUtil`、`TokenBlacklistService`、`ReactiveStringRedisTemplate`、
  `GatewayFilterChain`）用 Mockito mock，避免依赖 Redis/Nacos/真实下游。过滤器通过 `@InjectMocks`
  注入 mock 字段。
- **响应断言**：过滤器/处理器写回 `ServerWebExchange` 的响应体，通过 `MockServerWebExchange` 的
  `getBodyAsString()` 取回并断言 JSON 与错误码。
- **响应式**：`Mono` 普遍用 `.block()` 同步求值；`TokenBlacklistServiceTest` 用 `StepVerifier`
  验证 `Mono<Boolean>` 序列。
- **纯逻辑**：`RateLimiterConfig`、`SentinelCircuitBreakerConfig`、`ClientIpResolver`、
  `GatewayErrorWebExceptionHandler` 无外部依赖，直接实例化测试。

### 集成测试

- **Testcontainers 共享基础设施**：`InfraContainers` 以静态字段持有 Nacos
  （`nacos/nacos-server:v2.3.2`，healthcheck `/nacos/v1/console/health/readiness`）+ Redis
  （`redis:7.2-alpine`）容器；各 IT 类用 `@Container static final` 引用同一实例，跨类复用
  （JVM 退出时由 Testcontainers 清理）。
- **端口注入**：`@DynamicPropertySource` 调 `InfraContainers.register()` 把容器映射端口写入
  `spring.cloud.nacos.discovery/config.server-addr`、`spring.data.redis.host/port`；Nacos 2.x
  gRPC 端口（8848+1000）的随机映射问题，通过 `System.setProperty` 在 bootstrap 加载前注入
  `NACOS_ADDR`/`REDIS_HOST` 解决。
- **it profile**（`application-it.yml`）：声明测试期固定项——满足 HS512 的 64 字节 JWT 密钥、
  限流测试用低容量桶（replenishRate=1、burstCapacity=2）、`spring.cloud.nacos.config.import-check.enabled=false`
  避免容器未就绪时启动期硬失败。`@ActiveProfiles("it")` + `@SpringBootTest(RANDOM_PORT)`。
- **mock 下游**：`GatewayFilterChainIT` 用 JDK `com.sun.net.httpserver.HttpServer` 起轻量下游，经
  `NamingService.registerInstance("user-service", "host.docker.internal", port)` 注册到 Nacos，
  使 `lb://user-service` 路由可转发；下游捕获 `X-User-Id` 头供断言。
- **客户端**：`WebTestClient.bindToServer()` 打真实网关端口断言状态码与统一 JSON；`DynamicRouteIT`
  轮询 `RouteLocator.getRoutes()` 等待路由出现（最长 30s）。

## 未覆盖（建议手工冒烟）

以下场景需多实例下游或精确触发统计窗口，自动化成本高或易 flaky，建议手工冒烟验证：

| 模块 | 设计章节 | 原因 | 建议验证方式 |
| --- | --- | --- | --- |
| `LoadBalancerConfig` 轮询 | §3.3 | 需多实例下游 | 注册两个同服务实例，多次请求观察轮询分布 |
| `SentinelGatewayFilter` 实际熔断 | §6 | 需精确触发统计窗口，易 flaky | 下游持续 500/慢，观察 503 SERVICE_DEGRADED |
| `spring.cloud.bootstrap.enabled` 修复 | §11 | 需完整启动 | 启动网关观察是否读取 bootstrap.yml 连接真实 Nacos |
