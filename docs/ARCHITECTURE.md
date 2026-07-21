# 架构说明 (Design → Code 映射)

本文档将设计方案的各章节映射到本仓库的具体代码，便于对照查阅。

## 总体架构 (设计 §2)

```
客户端 → Nginx+Keepalived (TLS/VIP) → Spring Cloud Gateway 集群 → 后端微服务
                                              │
   支撑组件: Nacos(注册/配置) · Redis(限流/黑名单) · Prometheus+Grafana(监控) · Sentinel(熔断)
```

### 过滤器链顺序 (设计 §2.3)

| Order | 过滤器 | 阶段 | 失败行为 | 代码 |
| --- | --- | --- | --- | --- |
| -300 | RequestLogFilter | Pre | (不拦截) | `filter/RequestLogFilter.java` |
| -200 | IpBlackListFilter | Pre | 403 IP_FORBIDDEN | `filter/IpBlackListFilter.java` |
| -100 | JwtAuthGlobalFilter | Pre | 401 MISSING/EXPIRED/INVALID/REVOKED | `filter/JwtAuthGlobalFilter.java` |
| -50 | RequestRateLimiter | Pre | 429 RATE_LIMITED | `application.yml` 路由 filters |
| 0 | SentinelGatewayFilter | Pre | 503 SERVICE_DEGRADED | `config/SentinelCircuitBreakerConfig.java` |
| LOWEST | SecurityHeaderFilter | Post | (不拦截) | `filter/SecurityHeaderFilter.java` |

> 核心原则：任意 Pre-Filter 拦截即短路返回，不再转发后端。

## 模块映射

| 设计章节 | 实现要点 | 文件 |
| --- | --- | --- |
| §1 技术选型 | Spring Cloud Gateway 4.1 + SC Alibaba 2023.0.1 | `pom.xml` |
| §3.1 静态路由 | YAML routes | `application.yml` |
| §3.1 动态路由 | Nacos 监听 → RefreshRoutesEvent | `route/DynamicRouteListener.java` |
| §3.2 路径重写 | StripPrefix / RewritePath | `application.yml` |
| §3.3 负载均衡 | RoundRobin (可切换 Weighted) | `config/LoadBalancerConfig.java` |
| §4.2 令牌桶 | Redis Lua 原子脚本 | `resources/lua/token_bucket.lua` |
| §4.3 五维度限流 | global/route/user/ip/api KeyResolver | `config/RateLimiterConfig.java` |
| §5.1-5.4 JWT | JJWT 0.12.x (HS512, ≥64B 密钥校验) | `util/JwtUtil.java` |
| §5.3 鉴权过滤器 | 白名单 + 解析 + 注入 Header（含剥离外部伪造） | `filter/JwtAuthGlobalFilter.java` |
| §5.3 用户上下文 SDK | 下游解析 `X-User-*` 放入业务上下文（Servlet ThreadLocal / WebFlux Reactor Context） | `gateway-context-sdk/`，见 [`docs/CONTEXT.md`](CONTEXT.md) |
| §5.5 Token 黑名单 | Reactive Redis 非阻塞查询 | `service/TokenBlacklistService.java` |
| §6.1-6.2 熔断状态机 | Sentinel 慢调用比例 + 异常比例 | `config/SentinelCircuitBreakerConfig.java` |
| §6.3 降级响应 | DegradeException→503 / FlowException→429 | `handler/GatewayBlockRequestHandler.java` |
| §7.1 IP 黑名单 | Redis + 本地缓存 + 定时刷新 | `filter/IpBlackListFilter.java` |
| §7.2 CORS | 精确域名 + 凭证 | `config/CorsConfig.java` |
| §7.3 安全响应头 | nosniff/HSTS/CSP/X-Frame-Options | `filter/SecurityHeaderFilter.java` |
| §8 高可用 | K8s 滚动更新零停机 + HPA；jar+systemd+Nginx 反代（jar 部署见 [`docs/DEPLOY.md`](DEPLOY.md)） | `deploy/k8s.yaml` / `deploy/jar` / `deploy/nginx` |
| §8.2 无状态 | 状态全外置 (Nacos/Redis) | — |
| §8.3 健康检查 | liveness/readiness 探针 | `deploy/k8s.yaml` + `application.yml` (management) |
| §9.1 全链路追踪 | traceId（exchange 属性 + 日志显式 + 下游 Header） | `filter/RequestLogFilter.java` |
| §9.2-9.4 监控 | Actuator + Prometheus + 告警 | `application.yml` + `deploy/prometheus-alerts.yml` |
| §12 部署 | Dockerfile + K8s + jar 包部署（systemd + Nginx + Nacos MySQL 持久化） | `Dockerfile` / `deploy/k8s.yaml` / `deploy/jar` / `deploy/nginx` / `deploy/nacos` / [`docs/DEPLOY.md`](DEPLOY.md) |
| 附录 统一响应 | JSON 错误体 | `util/ResponseUtil.java` + `handler/GatewayErrorWebExceptionHandler.java` |

## 与设计文档的差异（实现修正）

1. **黑名单查询非阻塞**：原设计在 `JwtAuthGlobalFilter` 中用阻塞式 `RedisTemplate.hasKey`，
   会占用 Netty EventLoop。本实现改用 `ReactiveStringRedisTemplate`（`TokenBlacklistService`）。
2. **Token 黑名单职责分离**：原设计将 `revokeToken` 放在 `JwtUtil`。
   本实现将其拆到 `TokenBlacklistService`，`JwtUtil` 仅负责 JWT 签发/解析。
3. **JJWT 0.12.x 新 API**：原设计代码用的是 0.11.x 旧 API（`signWith(alg, secret)`），
   与 pom 中 0.12.5 版本不兼容。本实现改用 `Keys.hmacShaKeyFor` + `signWith(key, HS512)` +
   `Jwts.parser().verifyWith(key)`，并增加 ≥64 字节密钥校验。
4. **动态路由监听**：原设计用 `@NacosConfigListener`（需 nacos-spring-context 依赖）。
   本实现改用 spring-cloud-alibaba 自带的 `NacosConfigManager.getConfigService()` 注册监听，
   无需额外依赖；并修正了原代码中不存在的 `routeDefinitionWriter.deleteAll()`，
   改为遍历 `RouteDefinitionLocator` 删除已有路由。
5. **负载均衡**：原设计示例 `WeightedResponseTimeLoadBalancer` 构造器随小版本变化，
   本实现默认使用 API 稳定的 `RoundRobinLoadBalancer`，并在注释中说明切换方式。
6. **DegradeRule 重复设置**：原设计代码对 `minRequestAmount` 设置了两次（10 与 5），
   本实现统一为 10。
7. **404/502/504 统一 JSON 错误处理器**：设计附录列出但未给实现，初版沿用 Gateway
   默认行为。现已实现 `GatewayErrorWebExceptionHandler`（`ErrorWebExceptionHandler`，
   `@Order(-2)`，经 `@ConditionalOnMissingBean(ErrorWebExceptionHandler.class, CURRENT)` 替代
   Spring Boot 默认 `DefaultErrorWebExceptionHandler`）。映射：
   `NotFoundException`->404 `NOT_FOUND`、SCG `TimeoutException`->504 `GATEWAY_TIMEOUT`、
   `ResponseStatusException` 按 504/5xx->502 / 4xx 透传、其余 `Throwable`->502 `BAD_GATEWAY` 兜底，
   全部经 `ResponseUtil` 输出统一 JSON。前置过滤器短路返回的请求不进入此处理器（不抛异常）。
8. **Nacos bootstrap 显式启用**：Spring Cloud 2023 默认关闭 bootstrap 上下文，而本项目
   Nacos discovery/config 连接信息位于 `bootstrap.yml`。未启用时
   `NacosConfigDataMissingEnvironmentPostProcessor` 会因缺少 `spring.config.import` 抛
   `No spring.config.import set` 致**启动失败**。本实现于 `application.yml` 设
   `spring.cloud.bootstrap.enabled: true` 显式启用 bootstrap 以读取 `bootstrap.yml`
   （`spring-cloud-starter-bootstrap` 为遗留机制，未来可迁移至 `spring.config.import`）。
   同时移除 `bootstrap.yml` 中冗余的 `extension-configs`（动态路由由 `DynamicRouteListener`
   经 `ConfigService` 原始拉取，作为属性源加载会误绑 JSON 数组）。
9. **traceId 不写 MDC**：设计 §9.1 称「traceId MDC」，但 Spring Cloud Gateway 基于 Reactor +
   Netty，EventLoop 线程跨请求共享，直接 `MDC.put` 会导致 traceId 在不同请求日志间串号。
   本实现改为各过滤器从 exchange 属性取 traceId 并在日志消息中以 `[traceId]` 显式输出，
   移除 `logback-spring.xml` / `application.yml` 中始终为空的 `[%X{traceId}]`。下游
   `X-Trace-Id` Header 注入不受影响。
10. **token_bucket.lua 未接入**：设计 §4.2 映射至 `resources/lua/token_bucket.lua`，但实现
    实际使用 Spring Cloud Gateway 内置 `RequestRateLimiter` + `RedisRateLimiter`（其自带
    `RequestRateLimiter.lua` 原子令牌桶脚本），已满足「Redis Lua 原子脚本」意图。自定义脚本
    保留为参考实现（见文件头注释），未在运行时加载。
11. **Sentinel 降级处理器 API 修正**：设计代码使用 `BlockExceptionHandler` +
    `setBlockExceptionHandler`，二者在 sentinel-spring-cloud-gateway-adapter 1.8.6 中均不存在
    （编译失败）。本实现改用 `BlockRequestHandler` + `GatewayCallbackManager.setBlockHandler`
    （类名亦由 `GatewayBlockExceptionHandler` 改为 `GatewayBlockRequestHandler`）。
    `SentinelGatewayBlockExceptionHandler`（`WebExceptionHandler`）由 `SentinelSCGAutoConfiguration`
    自动装配，委托 `GatewayCallbackManager.getBlockHandler()` 生成响应体。
12. **SentinelGatewayFilter 顺序置 0**：`SentinelGatewayProperties.order` 默认
    `Integer.MIN_VALUE`（HIGHEST_PRECEDENCE），会使 Sentinel 熔断/流控早于
    RequestLog(-300)/IP(-200)/JWT(-100)/RateLimiter(-50) 执行，违背设计 §2.3 过滤器链顺序
    （应 Order=0，在限流之后）。本实现于 `application.yml` 设 `spring.cloud.sentinel.scg.order: 0`。
13. **动态路由初始加载**：原 `DynamicRouteListener` 仅 `addListener`，而 Nacos `addListener`
    不会投递当前配置值，导致网关重启后初始动态路由丢失。本实现改用
    `ConfigService.getConfigAndSignListener(...)` 一次完成「拉取当前配置 + 注册变更监听」，
    并在启动时应用初始路由；`destroy()` 亦改为按同一监听器实例移除（原实现新建匿名监听器，
    按 Nacos 身份匹配规则无法移除）。
14. **初始提交源码实际无法编译**：仓库 `target/classes` 中残留的旧 `.class` 掩盖了该问题
    （`mvn compile` 报「Nothing to compile」），强制重编译后方才暴露。已修复以下 API 不匹配：
    - `TokenBlacklistService`：`ReactiveValueOperations.set(k,v,long,TimeUnit)` 在 Spring Data Redis
      3.2 中不存在，改用 `set(k,v,Duration)`；
    - `SentinelCircuitBreakerConfig`：`CircuitBreakerStrategy.SLOW_CALL_RATIO` 实为 `SLOW_REQUEST_RATIO`，
      `DegradeRuleManager.loadDegradeRules` 实为 `loadRules`；
    - `RequestLogFilter`：缺失 `ClientIpResolver` 导入；
    - `SecurityHeaderFilter`：`onErrorResume(Throwable.class, err -> Mono.error(err))` 因 `Mono.fromRunnable`
      推断为 `Mono<Object>` 无法赋给 `Mono<Void>`，改用 `Mono.<Void>fromRunnable` + `doOnError`（原语义不变）。
