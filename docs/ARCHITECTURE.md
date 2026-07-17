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
| §5.3 鉴权过滤器 | 白名单 + 解析 + 注入 Header | `filter/JwtAuthGlobalFilter.java` |
| §5.5 Token 黑名单 | Reactive Redis 非阻塞查询 | `service/TokenBlacklistService.java` |
| §6.1-6.2 熔断状态机 | Sentinel 慢调用比例 + 异常比例 | `config/SentinelCircuitBreakerConfig.java` |
| §6.3 降级响应 | DegradeException→503 / FlowException→429 | `handler/GatewayBlockExceptionHandler.java` |
| §7.1 IP 黑名单 | Redis + 本地缓存 + 定时刷新 | `filter/IpBlackListFilter.java` |
| §7.2 CORS | 精确域名 + 凭证 | `config/CorsConfig.java` |
| §7.3 安全响应头 | nosniff/HSTS/CSP/X-Frame-Options | `filter/SecurityHeaderFilter.java` |
| §8 高可用 | K8s 滚动更新零停机 + HPA | `deploy/k8s.yaml` |
| §8.2 无状态 | 状态全外置 (Nacos/Redis) | — |
| §8.3 健康检查 | liveness/readiness 探针 | `deploy/k8s.yaml` + `application.yml` (management) |
| §9.1 全链路追踪 | traceId MDC + 下游 Header | `filter/RequestLogFilter.java` |
| §9.2-9.4 监控 | Actuator + Prometheus + 告警 | `application.yml` + `deploy/prometheus-alerts.yml` |
| §12 部署 | Dockerfile + K8s | `Dockerfile` / `deploy/k8s.yaml` |
| 附录 统一响应 | JSON 错误体 | `util/ResponseUtil.java` |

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
7. **未实现的部分**：404/502/504 的统一 JSON 错误处理器（设计附录列出但未给实现），
   沿用 Gateway 默认行为，详见 README。
