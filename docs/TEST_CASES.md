# 测试案例矩阵（设计文档 -> 单元测试）

本仓库的单元测试位于 `src/test/java/org/example/gateway/`，使用 **JUnit 5 + Mockito + Spring Test
（MockServerWebExchange）+ reactor-test**，按设计文档模块组织。运行：

```bash
mvn test
```

> 运行前提：`mvn test` 需联网补齐测试依赖（`spring-boot-starter-test`、`reactor-test`、`jjwt-impl`）。
> 本仓库 `.m2` 离线环境缺少这些 jar，故 `mvn test` 须在联网环境执行。

## 设计章节 -> 测试类映射

| 设计章节 | 测试类 | 关键用例 |
| --- | --- | --- |
| §5.1 / §5.4 JWT | `JwtUtilTest` | Access Token 签发->解析往返；claims 齐全；Refresh Token 最小声明；过期抛 `ExpiredJwtException`；签名被篡改抛 `SignatureException`；密钥 < 64B 抛 `IllegalStateException` |
| §5.5 Token 黑名单 | `TokenBlacklistServiceTest` | jti 在黑名单->true；不在->false；jti 空->false 且不查 Redis；revoke 以剩余 TTL 写入 |
| §5.3 JWT 鉴权过滤器 | `JwtAuthGlobalFilterTest` | 白名单放行；缺 Token->401 MISSING；过期->401 EXPIRED；非法->401 INVALID；吊销->401 REVOKED；有效->注入 `X-User-Id/Name/Roles` 并转发 |
| §7.1 IP 黑名单 | `IpBlackListFilterTest` | refresh 从 Redis 拉取填充缓存；命中->403 IP_FORBIDDEN 且不转发；未命中->放行；刷新异常保留旧缓存 |
| §7.1 客户端 IP 解析 | `ClientIpResolverTest` | XFF 首段 > X-Real-IP > remoteAddress > "unknown" 优先级 |
| §2.2 / §9.1 请求日志 | `RequestLogFilterTest` | 生成 traceId + startTime + clientIp 属性；注入下游 `X-Trace-Id`；转发 |
| §7.3 安全响应头 | `SecurityHeaderFilterTest` | 注入 nosniff / HSTS / CSP / X-Frame-Options / Referrer-Policy；移除 `Server` / `X-Powered-By` |
| §4.3 / §4.5 限流 Key | `RateLimiterConfigTest` | global / route / ip / api 维度 key 正确；user 维度优先 X-User-Id，缺失回退 IP |
| §6.2 熔断规则 | `SentinelCircuitBreakerConfigTest` | init 加载 order-service 两条规则（慢调用比例 0.6/500ms、异常比例 0.5）参数正确 |
| §6.3 降级响应 | `GatewayBlockRequestHandlerTest` | `DegradeException`->503 SERVICE_DEGRADED；`FlowException`->429 RATE_LIMITED |
| 附录 统一响应 | `GatewayErrorWebExceptionHandlerTest` | `NotFoundException`->404；`TimeoutException`->504；RSE 5xx->502、504->504、4xx 透传；未知->502 兜底；已提交不二次写入 |
| 附录 统一响应 | `ResponseUtilTest` | writeError 产出含 code/message/error/traceId/timestamp 的 JSON；traceId 自动从 exchange 属性回退 |

## 测试策略说明

- **Mock 化依赖**：外部组件（`JwtUtil`、`TokenBlacklistService`、`ReactiveStringRedisTemplate`、
  `GatewayFilterChain`）用 Mockito mock，避免依赖 Redis/Nacos/真实下游。过滤器通过 `@InjectMocks`
  注入 mock 字段。
- **响应断言**：过滤器/处理器写回 `ServerWebExchange` 的响应体，通过 `MockServerWebExchange` 的
  `getBodyAsString()` 取回并断言 JSON 与错误码。
- **响应式**：`Mono` 普遍用 `.block()` 同步求值；`TokenBlacklistServiceTest` 用 `StepVerifier`
  验证 `Mono<Boolean>` 序列。
- **纯逻辑**：`RateLimiterConfig`、`SentinelCircuitBreakerConfig`、`ClientIpResolver`、
  `GatewayErrorWebExceptionHandler` 无外部依赖，直接实例化测试。

## 未覆盖（需集成测试基础设施）

以下涉及外部组件或完整 Spring 上下文，超出单测范围，建议以集成测试 / 手工冒烟验证：

| 模块 | 原因 | 建议验证方式 |
| --- | --- | --- |
| `DynamicRouteListener` (§3.1) | 依赖 Nacos `ConfigService` 实时拉取 | 启动 Nacos，下发 `gateway-routes.json` 观察热更新 |
| `CorsConfig` (§7.2) | 需真实 WebFlux 上下文 | `WebTestClient` 发 OPTIONS 预检请求 |
| `LoadBalancerConfig` (§3.3) | 需下游服务实例 | 多实例注册 + 轮询验证 |
| `RedisRateLimiter` (§4.2) | 需真实 Redis + Lua | 压测触发 429 |
| `SentinelGatewayFilter` 实际拦截 (§6) | 需真实 Sentinel 规则引擎 + 下游 | 触发熔断观察 503 |
| `spring.cloud.bootstrap.enabled` 修复 (§11) | 需 Nacos 连接 | 启动网关观察是否读取 bootstrap.yml |
