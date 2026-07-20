package org.example.gateway.it;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.NacosFactory;
import com.sun.net.httpserver.HttpServer;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.filter.IpBlackListFilter;
import org.example.gateway.util.JwtUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 网关过滤器链端到端集成测试。见设计文档 §2.3 / §7.1 / §7.2 / §5.3 / 附录。
 *
 * <p>启动真实 Nacos + Redis 容器，并在宿主机起一个轻量 HttpServer 作为 {@code user-service}
 * 下游（经 Nacos 注册）。用 {@link WebTestClient} 打网关，验证过滤器链顺序与统一响应：
 * <ul>
 *   <li>§5.3 无 Token -> 401 MISSING_TOKEN（统一 JSON）；</li>
 *   <li>§7.1 IP 命中 Redis 黑名单 -> 403 IP_FORBIDDEN；</li>
 *   <li>§7.2 CORS 预检 -> 200 + Access-Control-Allow-Origin；</li>
 *   <li>附录 无匹配路由 -> 404 NOT_FOUND；</li>
 *   <li>§5.3 有效 JWT 转发 -> 下游收到 X-User-Id。</li>
 * </ul>
 *
 * <p>前置：Docker 守护进程运行中。
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
class GatewayFilterChainIT {

    @Container
    static final GenericContainer<?> NACOS = InfraContainers.NACOS;

    @Container
    static final GenericContainer<?> REDIS = InfraContainers.REDIS;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        InfraContainers.register(registry);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private IpBlackListFilter ipBlackListFilter;

    @Autowired
    private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;

    private static HttpServer downstream;
    private static NamingService namingService;
    private static final int DOWNSTREAM_PORT = 0; // 由 create 分配
    private static final AtomicReference<String> capturedUserId = new AtomicReference<>();

    private WebTestClient client;

    @BeforeAll
    static void startDownstreamAndRegister() throws Exception {
        downstream = HttpServer.create(new InetSocketAddress("0.0.0.0", DOWNSTREAM_PORT), 0);
        downstream.createContext("/", exchange -> {
            String userId = exchange.getRequestHeaders()
                    .getFirst(GatewayConstants.HEADER_USER_ID);
            capturedUserId.set(userId);
            byte[] body = "ok".getBytes();
            exchange.getResponseHeaders().set("Content-Type", MediaType.TEXT_PLAIN_VALUE);
            exchange.sendResponseHeaders(200, body.length);
            try (var os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        downstream.start();
        int actualPort = downstream.getAddress().getPort();

        namingService = buildNamingService();
        // Nacos 容器需经 host.docker.internal 访问宿主机下游
        namingService.registerInstance("user-service", "host.docker.internal", actualPort);
    }

    @AfterAll
    static void stopDownstream() throws NacosException {
        if (downstream != null) {
            downstream.stop(0);
        }
        if (namingService != null) {
            namingService.shutDown();
        }
    }

    @Test
    void missingToken_returns401UnifiedJson() {
        webTestClient().get().uri("/api/user/1")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo(401)
                .jsonPath("$.error").isEqualTo(GatewayConstants.ERR_MISSING_TOKEN);
    }

    @Test
    void ipBlacklist_returns403Forbidden() {
        // IpBlackListFilter 用本地缓存（30s 定时刷新），手动触发刷新使写入即时生效
        redisTemplate.opsForSet().add(GatewayConstants.KEY_IP_BLACKLIST, "203.0.113.66").block();
        ipBlackListFilter.refreshBlackList();

        webTestClient().get().uri("/api/user/1")
                .header(GatewayConstants.HEADER_X_FORWARDED_FOR, "203.0.113.66")
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath("$.error").isEqualTo(GatewayConstants.ERR_IP_FORBIDDEN);

        // 清理，避免影响其它测试
        redisTemplate.opsForSet().remove(GatewayConstants.KEY_IP_BLACKLIST, "203.0.113.66").block();
        ipBlackListFilter.refreshBlackList();
    }

    @Test
    void corsPreflight_returns200WithAllowOrigin() {
        webTestClient().options().uri("/api/user/1")
                .header("Origin", "https://www.example.com")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "https://www.example.com");
    }

    @Test
    void noMatchingRoute_returns404NotFound() {
        webTestClient().get().uri("/no/such/route")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.error").isEqualTo(GatewayConstants.ERR_NOT_FOUND);
    }

    @Test
    void validToken_forwardedWithUserIdHeader() {
        String token = jwtUtil.generateAccessToken(2002L, "bob", List.of("USER"), List.of());

        webTestClient().get().uri("/api/user/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk();

        assertNotNull(capturedUserId.get(), "下游应收到网关注入的 X-User-Id 头");
        org.junit.jupiter.api.Assertions.assertEquals("2002", capturedUserId.get());
    }

    private WebTestClient webTestClient() {
        if (client == null) {
            client = WebTestClient.bindToServer()
                    .baseUrl("http://localhost:" + port)
                    .build();
        }
        return client;
    }

    private static NamingService buildNamingService() throws NacosException {
        Properties props = new Properties();
        props.put(PropertyKeyConst.SERVER_ADDR, InfraContainers.nacosServerAddr());
        props.put(PropertyKeyConst.NAMESPACE, "public");
        return NacosFactory.createNamingService(props);
    }
}
