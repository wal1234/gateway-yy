package org.example.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * API 网关启动类。
 * <p>
 * 见设计文档 第10.2节。
 *
 * <ul>
 *   <li>{@code @EnableDiscoveryClient} - 注册到 Nacos 服务发现</li>
 *   <li>{@code @EnableScheduling} - 启用定时任务（IP 黑名单本地缓存刷新）</li>
 *   <li>基于 Spring Cloud Gateway (Netty + Reactor) 非阻塞模型</li>
 * </ul>
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableScheduling
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
