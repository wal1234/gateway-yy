# 优化方法注释与日志打印（排查导向）

## 背景与目标

用户反馈：**注释和日志不全，排查相对难**。

经全量审查，**注释质量本身不错**（多数类有引用设计文档章节的类级 Javadoc + 关键 "为什么" 的行内注释），真正的缺口在**日志**——尤其是鉴权、黑名单、序列化等关键路径几乎不打日志或只打 `e.getMessage()` 不带堆栈。本方案以**排查友好**为目标，补齐日志、修正错误日志缺堆栈的问题，并对少数排查高频点补充注释。

## 设计原则（约束）

1. **沿用现有 `[traceId]` 内联约定**：logback-spring.xml 与 application.yml 已明确，响应式 Netty 线程共享下写 MDC 不安全，故 traceId 以 `[{}]` 显式拼入消息。**不引入 MDC、不引入新 util 类**，保持风格一致、降低改动面。
2. **不改变业务行为**：仅加日志/注释，不改控制流、不改返回值、不改过滤器顺序。
3. **日志级别梯度**（`org.example.gateway` 默认 DEBUG，故 DEBUG 亦默认可见）：
   - `ERROR`：系统级失败，**必须带异常对象（堆栈）**
   - `WARN`：安全审计级（令牌吊销、令牌无效签名、降级、Redis 刷新失败等）
   - `INFO`：可运维的关键决策点（鉴权拒绝原因、启动期配置确认）
   - `DEBUG`：成功路径、高频细节（白名单放行、令牌通过、黑名单例行刷新）
4. **绝不打印 Token 原文**，仅打印 `jti` / `subject` / `path` / `ip`。
5. 注释只补排查高频点，不冗余、不重复设计文档。

## 改动清单（9 个 main 源文件）

### 1. `filter/JwtAuthGlobalFilter.java` —— 最大缺口（零日志 → 全链路可观测）

当前 401 返回时无法判断命中哪个分支。补齐：

- 白名单放行：`log.debug("[{}] 白名单放行: {}", traceId, path)`
- 缺少令牌：`log.info("[{}] JWT 拒绝(缺少令牌) | path={} | ip={}", ...)`
- 令牌已过期：`log.info("[{}] JWT 拒绝(令牌已过期) | path={} | subject={}", ...)`（`ExpiredJwtException` 含 claims 可取 subject）
- 令牌无效：`log.warn("[{}] JWT 拒绝(令牌无效) | path={} | err={}", ...)`（无效签名倾向攻击，提至 WARN）
- 令牌已吊销：`log.warn("[{}] JWT 拒绝(令牌已吊销) | jti={} | subject={}", ...)`（安全审计，WARN）
- 鉴权通过：`log.debug("[{}] JWT 通过 | subject={} | path={}", ...)`
- traceId 提取为局部变量复用（一处 `exchange.getAttribute(...)`，多处拼日志），避免重复调用

补充方法级 Javadoc：`extractToken`、`reject`、`isWhiteListed`、`joinClaim` 一句话说明。

### 2. `service/TokenBlacklistService.java` —— 加 `@Slf4j`，补审计与错误观测

- `revoke(...)`：`log.info("Token 已吊销 | jti={} | ttl={}ms", jti, expirationMillis)`（登出审计）
- `isRevoked(...)`：`.doOnError(e -> log.warn("Token 黑名单查询失败 | jti={} | {}", jti, e.getMessage(), e))`（观测 Redis 故障，不改变"异常向上传播"的现有 fail-closed 行为，仅注释说明该取舍）

### 3. `filter/RequestLogFilter.java` —— 错误日志补堆栈 + 增加路由信息

- 错误分支：`log.error("[{}] <- ERROR | {}ms | status={}", traceId, duration, status, err)`（最后一个 `Throwable` 参数由 SLF4J 自动打堆栈，**修正当前只打 message 无堆栈的排查盲点**）
- 响应日志增加已匹配路由 id（`ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR`），便于定位"打到哪条路由"
- 注释说明"响应阶段 status 可能为 null（异常路径）"

### 4. `util/ResponseUtil.java` —— 序列化失败不再静默

- 加 `@Slf4j`；`toJsonBytes` catch 分支补 `log.warn("响应序列化失败，返回兜底 500 | {}", e.getMessage(), e)`（修正当前静默吞错）

### 5. `filter/IpBlackListFilter.java` —— 刷新失败补堆栈

- `refreshBlackList()` catch：`log.warn("IP 黑名单刷新失败，沿用旧缓存", e)`（当前只打 message，补堆栈）
- 注释补充"本地缓存 fail-open：Redis 不可用时沿用旧缓存，命中精度下降但不阻断流量"

### 6. `util/JwtUtil.java` —— 加 `@Slf4j`，启动期确认密钥

- `init()` 成功后：`log.info("JWT 密钥已加载 ({} bits) | issuer={} | accessToken={}ms", keyBytes.length*8, issuer, accessTokenExpiration)`（确认密钥长度/签发者/过期策略，排查密钥配置问题）

### 7. `config/CorsConfig.java` —— 启动期打印生效来源

- 加 `@Slf4j`；`corsWebFilter()` 内 `log.info("CORS 已启用 | allowedOrigins={}", allowedOrigins)`（CORS 误配是高频排查项，启动即可见）

### 8. `config/LoadBalancerConfig.java` —— 启动期打印策略

- 加 `@Slf4j`；`log.info("负载均衡策略=RoundRobin | serviceId={}", serviceId)`（每个服务 Bean 创建一次，低频）

### 9. `config/RateLimiterConfig.java` —— 启动期说明默认维度

- 加 `@Slf4j`；`log.info("限流 KeyResolver 已注册 | 默认=userKeyResolver(@Primary)")`

## 不改动项（说明）

- **`GatewayConstants` / `ClientIpResolver` / 两个 handler / `DynamicRouteListener` / `GatewayApplication`**：注释与日志已足够（handlers 已带 `[traceId]` warn，DynamicRouteListener 日志完备，ClientIpResolver 是高频热路径不宜打日志）。`ClientIpResolver` 仅补一句"受信代理"假设注释。
- **测试代码**：注释已充分，不在本次范围。
- **不新增 util 类、不引入 MDC、不改过滤器顺序**。

## 验证

- `mvn test-compile -o` 通过（确保改动不破坏编译，离线）
- 不运行 *IT（需 Docker）；单元测试 `mvn test -o` 通过
- 人工核对日志级别梯度与现有 `[traceId]` 风格一致

## 影响面

- 仅日志输出与注释，无行为/接口/控制流变更
- 风险：`JwtAuthGlobalFilter` 鉴权拒绝日志若线上受攻击可能较吵——已用 INFO（可观测）+ WARN（安全级）梯度，且支持后续单独调 `logging.level.org.example.gateway.filter.JwtAuthGlobalFilter` 降级，计划文档中注明
