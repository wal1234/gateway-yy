# Plan：用户上下文传递与共享 SDK（网关增强 + gateway-context-sdk）

## 背景与需求

网关在 JWT 鉴权后需把"用户登录信息 + 角色信息"规范地交给下游微服务，并让微服务**方便地从上下文取用**
（而非每个接口手动读 header）。

**当前现状**：
- `JwtUtil.generateAccessToken` 签发的 claims 含 `sub`(userId)/`username`/`roles`/`permissions`/`jti`。
- `JwtAuthGlobalFilter.buildMutatedRequest` 只注入 `X-User-Id`/`X-User-Name`/`X-User-Roles`（**漏 permissions**）。
- `request.mutate().header(name, value)` 是**追加**语义，外部伪造的 `X-User-*` 不会被剥离（**安全隐患**）。
- 仓库内仅网关，无下游代码，无任何 `UserContext`/`ThreadLocal`/`Authentication` 机制。

## 决策（已与用户确认）

| 项 | 决策 |
| --- | --- |
| 落地方式 | 网关增强 + 新增 `gateway-context-sdk` 子模块（jar） |
| 下游技术栈 | 暂以 WebFlux 为主，保留 Servlet 口径 -> SDK 两套实现，`@ConditionalOnClass`/`@ConditionalOnWebApplication` 自动选择 |
| 传递字段 | 补全 permissions：`X-User-Id`/`X-User-Name`/`X-User-Roles`/`X-User-Permissions` |

## A. 网关侧增强（`src/main/java`）

1. **`GatewayConstants`** -- 新增常量：
   - `HEADER_USER_PERMISSIONS = "X-User-Permissions"`

2. **`JwtAuthGlobalFilter.buildMutatedRequest`** -- 两项修复：
   - **剥离外部伪造受信 header**：注入前先 `request.mutate().headers(h -> { h.remove(HEADER_USER_ID); h.remove(HEADER_USER_NAME); h.remove(HEADER_USER_ROLES); h.remove(HEADER_USER_PERMISSIONS); })`，再追加网关认证后的值。`mutate` 的 consumer 先于 `header()` 执行，保证最终下游只拿到网关注入的单值。
   - **补 permissions**：从 `claims.get("permissions")` 取 `List`，逗号拼接，注入 `X-User-Permissions`（与现有 roles 拼接逻辑一致）。
   - 抽 `joinClaim(claims, key)` 私有方法复用 roles/permissions 拼接。

3. **网关测试** -- `JwtAuthGlobalFilterTest`：
   - 更新 `validToken_injectsUserInfoHeadersAndPassesThrough`：补 `when(claims.get("permissions")).thenReturn(List.of("user:read","order:write"))`，断言 `X-User-Permissions = "user:read,order:write"`。
   - 新增 `forgedHeaders_areStrippedBeforeInjection`：构造请求带伪造 `X-User-Id: 9999` + 有效 token（claims userId=1001），断言下游 `X-User-Id` 唯一且为 `1001`（`getFirst` 取到网关值，且 `size()==1`）。

> 网关侧不引入用户上下文（网关无状态，`RequestLogFilter` 在 JWT 之前执行也拿不到 userId）。
> 网关职责仅限安全传递。

## B. 新增 `gateway-context-sdk/` 模块（独立 pom，不聚合，零回归）

**模块化方式**：独立目录 `gateway-context-sdk/` + 独立 `pom.xml`，**不**改根 pom 为聚合
（避免移动现有网关源码、破坏构建/测试路径）。下游 `mvn -f gateway-context-sdk/pom.xml install` 装入本地仓库后引入。

- `groupId=org.example`，`artifactId=gateway-context-sdk`，`version=1.0.0`
- `parent=spring-boot-starter-parent:3.2.5`（与网关对齐，Java 17）
- 依赖范围：`spring-boot-starter`（compile）；`spring-web`/`spring-webflux`/`jakarta.servlet-api`（**optional**，避免强加 web 栈）
- 自动配置：Spring Boot 3.x `@AutoConfiguration` + `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`

### 模块结构

```
gateway-context-sdk/
├── pom.xml
└── src/main/java/org/example/gateway/sdk/
    ├── UserContext.java                        # record(userId, username, roles, permissions) 不可变
    ├── UserContextConstants.java               # header 字符串常量（与网关 GatewayConstants 同值，注释强调一致）
    ├── UserContextResolver.java               # 从 HttpHeaders 解析 -> UserContext（共享，框架无关）
    ├── servlet/
    │   ├── ServletUserContextHolder.java      # ThreadLocal<UserContext>，get/set/clear
    │   ├── UserContextServletFilter.java       # jakarta.servlet.Filter：解析->set->finally clear
    │   └── UserContextServletAutoConfiguration.java  # @ConditionalOnWebApplication(SERVLET)
    └── webflux/
        ├── UserContextWebFilter.java          # WebFilter：解析->exchange.attributes + contextWrite(Reactor Context)
        ├── UserContextWebFluxAutoConfiguration.java  # @ConditionalOnWebApplication(REACTIVE)
        └── (WebFlux 下访问：exchange 属性 / Reactor Context，见下)
└── src/main/resources/META-INF/spring/
    └── org.springframework.boot.autoconfigure.AutoConfiguration.imports
```

### 共享层

- **`UserContext`**：`record UserContext(Long userId, String username, List<String> roles, List<String> permissions)`。
- **`UserContextConstants`**：`X-User-Id`/`X-User-Name`/`X-User-Roles`/`X-User-Permissions` 字符串常量（注释：须与网关 `GatewayConstants` 保持一致）。
- **`UserContextResolver`**：`static UserContext resolve(HttpHeaders headers)` -- 取首值、按逗号拆 roles/permissions 为 List。框架无关，两套实现共用。

### Servlet 实现（保留口径）

- `ServletUserContextHolder`：`ThreadLocal<UserContext>`，`static UserContext get()`/`static void set(ctx)`/`static void clear()`。
- `UserContextServletFilter`：`doFilter` 中 `resolve(request)` -> `set` -> `try { chain } finally { clear() }`（防线程池串号）。
- `UserContextServletAutoConfiguration`：`@ConditionalOnWebApplication(type=SERVLET)` + `@ConditionalOnClass(Filter.class)`，注册 Filter bean。

### WebFlux 实现（主用）

- `UserContextWebFilter`：`WebFilter.filter` 中 `resolve(exchange.getRequest().getHeaders())` -> `exchange.getAttributes().put(KEY, ctx)`，并 `chain.filter(exchange).contextWrite(Context.of(KEY, ctx))`（Reactor Context 传播）。
- `UserContextWebFluxAutoConfiguration`：`@ConditionalOnWebApplication(type=REACTIVE)`，注册 WebFilter bean。
- **WebFlux 访问入口**（响应式下静态全局获取不安全）：
  - 注入 `ServerWebExchange` 后 `exchange.getAttribute(KEY)`，或
  - 响应式链内 `Mono.deferContextualLookup(View.class)` 从 Reactor Context 取。
  - SDK 提供 `UserContextWebFluxAccess.from(exchange)` 与 `Mono<UserContext> UserContextWebFluxAccess.current()`（从 Context 读）工具方法，文档说明响应式取用方式。

### 条件装配

- 两套 AutoConfiguration 各自 `@ConditionalOnWebApplication(SERVLET/REACTIVE)`，互斥，下游按类型自动生效。
- Servlet 类引用 `jakarta.servlet`，optional 依赖保证纯 WebFlux 下游不报错（类缺失则配置不装配）。

## C. SDK 测试（`gateway-context-sdk/src/test`）

- `UserContextResolverTest`：header 解析（roles/permissions 按逗号拆、空值兜底）。
- `UserContextServletFilterTest`：MockFilterChain，断言 doFilter 期间 `ServletUserContextHolder.get()` 有值、`finally` 后 ThreadLocal 清空。
- `UserContextWebFilterTest`：用 `MockServerWebExchange` 构造带 `X-User-*` 的请求，断言 exchange attributes 与 Reactor Context 含 `UserContext`。

## D. 文档

- **新增 `docs/CONTEXT.md`**：用户上下文 SDK 使用指南
  - 引入方式（`<dependency> org.example:gateway-context-sdk:1.0.0 </dependency>` + 构建 `mvn -f gateway-context-sdk/pom.xml install`）
  - 自动配置说明（Servlet/WebFlux 自动选择）
  - 业务取用示例（Servlet：`ServletUserContextHolder.get().getUserId()`；WebFlux：`UserContextWebFluxAccess.from(exchange)` / Reactor Context）
  - **安全注意**：下游只信任网关注入的 `X-User-*`；网关已剥离外部伪造值（见网关增强 §A.2），下游无需重复剥离，但不应将这些 header 暴露给前端响应。
- **更新 `README.md`**：目录结构加 `gateway-context-sdk/`；功能特性表加"用户上下文 SDK"行（链接 CONTEXT.md）。
- **更新 `docs/ARCHITECTURE.md`**：§5.3 补 permissions 注入 + header 剥离修正；新增"用户上下文 SDK"模块映射行（指向 CONTEXT.md）；§5.3 注入 header 列表补 `X-User-Permissions`。

## 实施顺序

1. 网关侧：`GatewayConstants` 加常量 -> `JwtAuthGlobalFilter` 剥离+补 permissions -> 更新/新增测试
2. SDK 模块：`pom.xml` -> 共享层（UserContext/Constants/Resolver）-> Servlet 实现+自动配置 -> WebFlux 实现+自动配置 -> `AutoConfiguration.imports` -> SDK 测试
3. 文档：`docs/CONTEXT.md` -> 更新 README -> 更新 ARCHITECTURE
4. 验证

## 关键约束与一致性校验点

- **header 字符串一致**：网关 `GatewayConstants` 与 SDK `UserContextConstants` 的 4 个 header 字符串必须完全相同（`X-User-Id`/`X-User-Name`/`X-User-Roles`/`X-User-Permissions`），两处各自硬编码 + 注释强调。
- **剥离顺序**：`mutate().headers(remove)` 必须在 `.header(add)` 之前调用（consumer 先执行）。
- **roles/permissions 拼接**：网关侧逗号拼接、SDK 侧按逗号拆分，两端格式契约一致（无空格、无引号）。
- **Java 17**：SDK 用 `record`，与网关一致。
- **Spring Boot 3.2.5**：SDK parent 与网关对齐；自动配置用 `AutoConfiguration.imports`（非旧 `spring.factories`）。
- **零回归**：SDK 独立 pom 不影响根 `mvn test`/`mvn package`；网关仅改 2 文件 + 测试。

## 验证方式

- 网关：`mvn test`（surefire）全绿，新增的伪造剥离测试与 permissions 断言通过；`mvn clean package -DskipTests` 仍产出 `target/api-gateway.jar`
- SDK：`mvn -f gateway-context-sdk/pom.xml test` 全绿；`mvn -f gateway-context-sdk/pom.xml install` 产出 jar 入本地仓库
- 一致性：网关与 SDK header 字符串逐一比对

## 不在范围

- 登录签发逻辑（不在本仓库，下游 auth 服务负责生成含完整 claims 的 JWT）
- 下游微服务业务代码（仅提供 SDK + 文档示例）
- 网关侧用户上下文（网关无状态，不需要）
- 修改 `JwtUtil` claims 结构（现有 claims 已满足，仅补传递）
