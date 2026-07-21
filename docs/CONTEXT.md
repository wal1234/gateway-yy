# 用户上下文 SDK（gateway-context-sdk）

网关在 JWT 鉴权后，把"用户登录信息 + 角色信息"注入 HTTP header 传给下游；
**`gateway-context-sdk`** 负责在下游微服务中解析这些 header 并放入业务上下文，供接口直接取用。

## 传递的 header 契约

网关 `JwtAuthGlobalFilter`（鉴权后）向下游注入：

| Header | 来源 JWT claim | 示例 |
| --- | --- | --- |
| `X-User-Id` | `sub` | `1001` |
| `X-User-Name` | `username` | `alice` |
| `X-User-Roles` | `roles`（逗号拼接） | `ADMIN,USER` |
| `X-User-Permissions` | `permissions`（逗号拼接） | `user:read,order:write` |

> 网关在注入前**剥离外部伪造的同名 header**（防止客户端绕过鉴权伪造身份），
> 下游收到的这些 header 可信。详见网关 `JwtAuthGlobalFilter.buildMutatedRequest`。
>
> **契约一致性**：网关 `GatewayConstants` 与本 SDK `UserContextConstants` 的 4 个 header 字符串
> 必须完全相同（两处各自硬编码，改动需同步）。

## 构建 SDK 并引入下游

SDK 是独立 Maven 模块（不随网关聚合）。先安装到本地/私服仓库：

```bash
mvn -f gateway-context-sdk/pom.xml clean install
# 产物：~/.m2/repository/org/example/gateway-context-sdk/1.0.0/gateway-context-sdk-1.0.0.jar
```

下游微服务 `pom.xml` 引入：

```xml
<dependency>
    <groupId>org.example</groupId>
    <artifactId>gateway-context-sdk</artifactId>
    <version>1.0.0</version>
</dependency>
```

## 自动配置

引入依赖即生效，**无需任何配置**。SDK 通过 Spring Boot 3.x 自动装配，按下游类型二选一：

| 下游类型 | 装配的组件 | 上下文载体 |
| --- | --- | --- |
| Servlet（Spring MVC） | `UserContextServletFilter` | `ThreadLocal`（请求结束 finally 清理） |
| WebFlux（Reactor） | `UserContextWebFilter` | `ServerWebExchange` 属性 + Reactor Context |

两者经 `@ConditionalOnWebApplication(SERVLET/REACTIVE)` 互斥，自动选择。
SDK 的 `spring-webflux` / `jakarta.servlet-api` 为 `optional`，不强加给下游--下游有什么就装配什么。

## 业务取用示例

### Servlet（Spring MVC）

```java
import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.servlet.ServletUserContextHolder;

@GetMapping("/api/order/mine")
public List<Order> myOrders() {
    UserContext ctx = ServletUserContextHolder.get();
    Long userId = ctx.userId();                    // 1001
    boolean isAdmin = ctx.roles().contains("ADMIN");
    return orderService.findByUser(userId);
}
```

`UserContextServletFilter` 在请求开始解析 header 并放入 `ThreadLocal`，请求结束 `finally` 清理，
避免线程池复用串号。**响应式链下请勿使用此方式**。

### WebFlux（Reactor）

响应式环境不用 `ThreadLocal`（EventLoop 线程跨请求共享不安全），两种取法：

```java
import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.webflux.UserContextWebFluxAccess;

// 方式一：注入 ServerWebExchange（适合 Controller 入口）
@GetMapping("/api/order/mine")
public Mono<List<Order>> myOrders(ServerWebExchange exchange) {
    UserContext ctx = UserContextWebFluxAccess.from(exchange);
    return orderService.findByUser(ctx.userId());
}

// 方式二：从 Reactor Context 取（适合深层响应式链，无需透传 exchange）
public Mono<List<Order>> deepChain() {
    return UserContextWebFluxAccess.current()
            .flatMap(ctx -> orderService.findByUser(ctx.userId()));
}
```

## 安全注意事项

1. **只信任网关注入的 header**：下游不得将 `X-User-*` 暴露给前端响应体，也不应自行修改。
2. **内部调用**：下游服务间直接调用（不经网关）时不会带 `X-User-*`，需自行注入或用服务间鉴权令牌；
   SDK 在 header 缺失时返回空上下文（`userId=null`、列表为空），业务应据此判定未鉴权。
3. **网关前置**：`X-User-*` 的可信性依赖"请求必经网关"这一前提。下游若直接对外暴露端口，
   攻击者可绕过网关伪造 header。生产环境应确保下游端口仅网关可达（Nginx/网络策略）。

## 模块结构

```
gateway-context-sdk/
├── pom.xml
└── src/main/java/org/example/gateway/sdk/
    ├── UserContext.java                     # record(userId, username, roles, permissions)
    ├── UserContextConstants.java            # header 字符串常量（须与网关一致）
    ├── UserContextResolver.java            # 框架无关解析（Function<String,String> 头访问器）
    ├── servlet/
    │   ├── ServletUserContextHolder.java   # ThreadLocal 持有者
    │   ├── UserContextServletFilter.java   # Filter：解析->set->finally clear
    │   └── UserContextServletAutoConfiguration.java
    └── webflux/
        ├── UserContextWebFilter.java       # WebFilter：解析->exchange 属性 + Reactor Context
        ├── UserContextWebFluxAccess.java   # from(exchange) / current()
        └── UserContextWebFluxAutoConfiguration.java
```

## 测试

```bash
mvn -f gateway-context-sdk/pom.xml test
# UserContextResolverTest(5) + UserContextServletFilterTest(3) + UserContextWebFilterTest(3) = 11
```
