package org.example.gateway.it;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.NacosFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 动态路由集成测试。见设计文档 §3.1。
 *
 * <p>验证：Nacos 下发 {@code gateway-routes.json} 后，网关 {@link DynamicRouteListener}
 * 在启动期拉取初始配置（修正 #13），并在后续变更时热更新路由表（无需重启）。
 *
 * <p>前置：Docker 守护进程运行中。首次会拉取 {@code nacos/nacos-server:v2.3.2} 镜像。
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
class DynamicRouteIT {

    @Container
    static final GenericContainer<?> NACOS = InfraContainers.NACOS;

    private static ConfigService configService;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        InfraContainers.register(registry);
    }

    @BeforeAll
    static void publishInitialRoute() throws NacosException {
        configService = buildConfigService();
        configService.publishConfig("gateway-routes.json", "GATEWAY_GROUP", INITIAL_ROUTES, "json");
    }

    @AfterAll
    static void cleanup() throws NacosException {
        if (configService != null) {
            configService.removeConfig("gateway-routes.json", "GATEWAY_GROUP");
            configService.shutDown();
        }
    }

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void initialDynamicRoute_isLoadedOnStartup() throws Exception {
        // 等待 DynamicRouteListener 拉取并应用初始配置
        boolean found = awaitRoute("user-service-dynamic", 30);
        assertTrue(found, "启动期应加载 Nacos 中的初始动态路由 user-service-dynamic");
    }

    @Test
    void routeUpdate_isAppliedWithoutRestart() throws Exception {
        // 下发新路由
        configService.publishConfig("gateway-routes.json", "GATEWAY_GROUP", UPDATED_ROUTES, "json");
        boolean found = awaitRoute("product-service-dynamic", 30);
        assertTrue(found, "路由变更后应热更新出现 product-service-dynamic");
    }

    /** 轮询路由表，最长 timeout 秒内出现指定 routeId 即返回 true。 */
    private boolean awaitRoute(String routeId, int timeoutSeconds) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            boolean hit = routeLocator.getRoutes()
                    .filter(r -> routeId.equals(r.getId()))
                    .take(1)
                    .hasElement()
                    .block();
            if (Boolean.TRUE.equals(hit)) {
                return true;
            }
            Thread.sleep(1000);
        }
        return false;
    }

    private static ConfigService buildConfigService() throws NacosException {
        Properties props = new Properties();
        props.put(PropertyKeyConst.SERVER_ADDR, InfraContainers.nacosServerAddr());
        props.put(PropertyKeyConst.NAMESPACE, "public");
        return NacosFactory.createConfigService(props);
    }

    // 与 application.yml 静态路由不冲突的动态路由示例
    private static final String INITIAL_ROUTES = """
            [
              {
                "id": "user-service-dynamic",
                "uri": "lb://user-service",
                "predicates": [ { "name": "Path", "args": { "_genkey_0": "/api/user/**" } } ],
                "filters": [ { "name": "StripPrefix", "args": { "_genkey_0": "1" } } ],
                "order": 0
              }
            ]
            """;

    private static final String UPDATED_ROUTES = """
            [
              {
                "id": "user-service-dynamic",
                "uri": "lb://user-service",
                "predicates": [ { "name": "Path", "args": { "_genkey_0": "/api/user/**" } } ],
                "filters": [ { "name": "StripPrefix", "args": { "_genkey_0": "1" } } ],
                "order": 0
              },
              {
                "id": "product-service-dynamic",
                "uri": "lb://product-service",
                "predicates": [ { "name": "Path", "args": { "_genkey_0": "/api/product/**" } } ],
                "filters": [ { "name": "StripPrefix", "args": { "_genkey_0": "1" } } ],
                "order": 0
              }
            ]
            """;
}
