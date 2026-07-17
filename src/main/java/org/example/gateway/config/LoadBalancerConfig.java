package org.example.gateway.config;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.core.ReactorLoadBalancer;
import org.springframework.cloud.loadbalancer.core.RoundRobinLoadBalancer;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 负载均衡策略配置。见设计文档 第3.3节。
 *
 * <p>默认使用 {@link RoundRobinLoadBalancer}（轮询），其构造器在
 * Spring Cloud LoadBalancer 4.1.x 中 API 稳定。
 *
 * <p>如需切换为「响应时间加权」或「最少连接」：
 * <ol>
 *   <li>在下游服务启用 {@code spring-cloud-loadbalancer} 的
 *       {@code WeightedResponseTimeServiceInstanceListSupplier} 指标采集；</li>
 *   <li>将下方 return 替换为 {@code WeightedResponseTimeLoadBalancer}
 *       (注意其构造器随小版本变化，请以实际依赖 API 为准)；</li>
 *   <li>或实现自定义 {@code ReactorServiceInstanceLoadBalancer}。</li>
 * </ol>
 */
@Configuration
public class LoadBalancerConfig {

    @Bean
    ReactorLoadBalancer<ServiceInstance> reactorServiceInstanceLoadBalancer(
            Environment environment, LoadBalancerClientFactory factory) {
        String serviceId = environment.getProperty(LoadBalancerClientFactory.PROPERTY_NAME);
        return new RoundRobinLoadBalancer(
                factory.getLazyProvider(serviceId, ServiceInstanceListSupplier.class),
                serviceId);
    }
}
