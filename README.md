# Java API Gateway

基于 **Spring Cloud Gateway 4.1.x + Nacos 2.3.x + Redis 7.2 + Sentinel 1.8.x**（JDK 17）的 API 网关。
完整设计方案见 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)。

## 功能特性

| 能力 | 实现类 | 设计文档 |
| --- | --- | --- |
| 请求日志 / traceId | `RequestLogFilter` (Order=-300) | §2.2 / §9.1 |
| IP 黑名单 | `IpBlackListFilter` (Order=-200) | §7.1 |
| JWT 鉴权 + 用户信息注入 | `JwtAuthGlobalFilter` (Order=-100) | §5.3 |
| 多维度限流（Redis 令牌桶） | `RateLimiterConfig` + `token_bucket.lua` | §4 |
| 熔断降级（Sentinel） | `SentinelCircuitBreakerConfig` + `GatewayBlockRequestHandler` | §6 |
| 动态路由（Nacos 热更新） | `DynamicRouteListener` | §3.1 |
| 安全响应头 | `SecurityHeaderFilter` (Post) | §7.3 |
| CORS 跨域 | `CorsConfig` | §7.2 |
| Token 黑名单 | `TokenBlacklistService` | §5.5 |
| 负载均衡 | `LoadBalancerConfig` | §3.3 |

## 目录结构

```
src/main/java/org/example/gateway/
├── GatewayApplication.java        # 启动类 (@EnableDiscoveryClient + @EnableScheduling)
├── config/
│   ├── CorsConfig.java            # CORS 跨域
│   ├── LoadBalancerConfig.java    # 负载均衡策略 (默认轮询)
│   ├── RateLimiterConfig.java     # 五维度 KeyResolver
│   └── SentinelCircuitBreakerConfig.java  # 熔断规则
├── filter/
│   ├── RequestLogFilter.java      # 请求日志 + traceId (Order=-300)
│   ├── IpBlackListFilter.java    # IP 黑名单 (Order=-200)
│   ├── JwtAuthGlobalFilter.java   # JWT 鉴权 (Order=-100)
│   └── SecurityHeaderFilter.java  # 安全响应头 (Post, 最低优先级)
├── handler/
│   ├── GatewayBlockRequestHandler.java      # Sentinel 限流/熔断统一降级响应
│   └── GatewayErrorWebExceptionHandler.java # 404/502/504 全局异常统一 JSON 响应
├── route/
│   └── DynamicRouteListener.java  # Nacos 动态路由监听
├── service/
│   └── TokenBlacklistService.java # Redis Token 黑名单 (Reactive)
├── util/
│   ├── JwtUtil.java               # JWT 签发/解析 (JJWT 0.12.x)
│   ├── ResponseUtil.java          # 统一 JSON 响应
│   └── ClientIpResolver.java      # 客户端真实 IP 解析
└── constant/
    └── GatewayConstants.java      # Header / Redis Key / 错误码常量

src/main/resources/
├── bootstrap.yml                  # Nacos 引导配置
├── application.yml                # 主配置 (路由/Redis/JWT/监控)
├── logback-spring.xml            # 日志 (含 traceId MDC)
├── lua/token_bucket.lua          # Redis 令牌桶 Lua 原子脚本
└── gateway-routes.json           # Nacos 动态路由示例 (下发到 Nacos)

deploy/
├── docker-compose.yml            # 本地 Nacos + Redis + Sentinel
├── k8s.yaml                      # K8s Deployment/Service/HPA
├── prometheus-alerts.yml         # Prometheus 告警规则
Dockerfile                        # 容器镜像
```

## 快速开始

### 1. 启动基础设施

```bash
docker compose -f deploy/docker-compose.yml up -d
# Nacos: http://localhost:8848/nacos  (默认账号 nacos/nacos)
# Redis: localhost:6379
# Sentinel: http://localhost:9090
```

### 2. 在 Nacos 下发动态路由（可选）

在 Nacos 控制台创建配置：
- **Data ID**: `gateway-routes.json`
- **Group**: `GATEWAY_GROUP`
- **内容**: 参照 `src/main/resources/gateway-routes.json`

### 3. 构建并运行

```bash
mvn clean package -DskipTests
java -jar target/api-gateway.jar
# 或
docker build -t api-gateway:1.0.0 .
docker run -p 8080:8080 \
  -e NACOS_ADDR=host.docker.internal:8848 \
  -e REDIS_HOST=host.docker.internal \
  -e JWT_SECRET=<base64-of->=64bytes> \
  api-gateway:1.0.0
```

网关启动后访问：
- 健康检查: `http://localhost:8080/actuator/health`
- 路由表: `http://localhost:8080/actuator/gateway/routes`
- Prometheus 指标: `http://localhost:8080/actuator/prometheus`

## 鉴权白名单

以下路径无需 JWT（见 `JwtAuthGlobalFilter`）：
`/api/auth/login`、`/api/auth/register`、`/api/auth/refresh`、`/api/public/**`、`/actuator/health/**`

## 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `NACOS_ADDR` | `nacos:8848` | Nacos 地址 |
| `NACOS_NAMESPACE` | `public` | Nacos 命名空间 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `redis` / `6379` / 空 | Redis 连接 |
| `JWT_SECRET` | 内置 base64（仅测试） | **生产必须替换**，base64 解码后 >= 64 字节 |
| `SENTINEL_DASHBOARD` | `sentinel:8080` | Sentinel 控制台 |
| `SPRING_PROFILES_ACTIVE` | `dev` | Spring profile |

## 错误响应格式

```json
{
  "code": 401,
  "message": "令牌已过期",
  "error": "TOKEN_EXPIRED",
  "traceId": "a1b2c3d4e5f6",
  "timestamp": "2026-07-17T15:20:30+08:00"
}
```

错误码总表见设计文档附录。`401/403/429/503` 由对应过滤器 / Sentinel 处理器短路返回；
`404 NOT_FOUND` / `502 BAD_GATEWAY` / `504 GATEWAY_TIMEOUT` 由
`GatewayErrorWebExceptionHandler`（`ErrorWebExceptionHandler`，`@Order(-2)`，替代 Spring Boot
默认实现）统一为标准 JSON：`NotFoundException`->404、SCG `TimeoutException`->504、
`ResponseStatusException` 504/5xx->502（4xx 透传状态码）、其余 `Throwable`->502 兜底。
详见 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) 修正 #7。

## 部署

K8s 部署清单见 `deploy/k8s.yaml`（含 Deployment / Service / HPA / 健康探针 / 滚动更新零停机）。

## 注意事项

1. **JWT 密钥**：默认 `jwt.secret` 仅供测试，生产环境必须通过 `JWT_SECRET` 注入一个 base64 编码、
   解码后 ≥ 64 字节的密钥（HS512 要求 ≥ 512 bit）。
2. **无状态设计**：网关节点完全无状态，路由表/限流计数/Token 黑名单均外置到 Nacos/Redis，
   可随时水平扩缩容。
3. **非阻塞**：黑名单查询使用 `ReactiveStringRedisTemplate`，避免阻塞 Netty EventLoop；
   IP 黑名单本地缓存由 `@Scheduled` 在独立线程刷新。
