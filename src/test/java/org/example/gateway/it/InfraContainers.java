package org.example.gateway.it;

import com.alibaba.nacos.api.PropertyKeyConst;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;

import java.time.Duration;

/**
 * 集成测试共享基础设施：Nacos + Redis 容器 + 属性注入。
 *
 * <p>各 IT 类用 {@code @DynamicPropertySource} 静态方法调用 {@link #register(DynamicPropertyRegistry)}
 * 注入容器地址。容器以静态字段持有，跨测试类复用（Testcontainers 会在 JVM 退出时清理）。
 *
 * <p>Nacos 2.x 客户端按 {@code serverAddr 主端口 + 1000} 推导 gRPC 端口（8848->9848）。
 * Testcontainers 默认将端口映射到宿主机随机端口，会破坏此推导；故通过
 * {@link System#setProperty} 在 bootstrap 加载前把 {@code NACOS_ADDR} 注入为
 * {@code host:mappedPort}，并由 Nacos 客户端默认推导 gRPC。
 */
@SuppressWarnings("resource") // NACOS/REDIS 由各 IT 类的 @Container 字段管理生命周期，非泄漏
public final class InfraContainers {

    public static final Network NETWORK = Network.newNetwork();

    public static final GenericContainer<?> NACOS = new GenericContainer<>("nacos/nacos-server:v2.3.2")
            .withNetwork(NETWORK)
            .withNetworkAliases("nacos-it")
            .withEnv("MODE", "standalone")
            .withExposedPorts(8848, 9848)
            .waitingFor(Wait.forHttp("/nacos/v1/console/health/readiness")
                    .forPort(8848)
                    .forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    public static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("redis-it")
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    private InfraContainers() {
    }

    /** 宿主机访问 Nacos 的地址（主端口；客户端自动推导 gRPC = +1000）。 */
    public static String nacosServerAddr() {
        return NACOS.getHost() + ":" + NACOS.getMappedPort(8848);
    }

    /** 注入 Nacos/Redis 地址到 Spring 配置；同时通过 System property 覆盖 bootstrap 阶段占位符。 */
    public static void register(DynamicPropertyRegistry registry) {
        // bootstrap 阶段的 ${NACOS_ADDR}/${REDIS_HOST} 占位符在此前由 System property 生效
        System.setProperty(PropertyKeyConst.SERVER_ADDR, nacosServerAddr());
        System.setProperty("NACOS_ADDR", nacosServerAddr());
        System.setProperty("REDIS_HOST", REDIS.getHost());
        System.setProperty("REDIS_PORT", String.valueOf(REDIS.getMappedPort(6379)));
        registry.add("spring.cloud.nacos.discovery.server-addr", InfraContainers::nacosServerAddr);
        registry.add("spring.cloud.nacos.config.server-addr", InfraContainers::nacosServerAddr);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }
}
