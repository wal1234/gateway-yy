package org.example.gateway.route;

import com.alibaba.cloud.nacos.NacosConfigManager;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionLocator;
import org.springframework.cloud.gateway.route.RouteDefinitionWriter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * 动态路由监听器（Nacos 配置中心）。见设计文档 第3.1节。
 *
 * <p>监听 dataId = {@code gateway-routes.json} 的配置变更，解析为
 * {@link RouteDefinition} 列表后：删除现有动态路由 -> 保存新路由 -> 发布
 * {@link RefreshRoutesEvent}，实现路由热更新而无需重启网关。
 *
 * <p>使用 spring-cloud-alibaba 提供的 {@link NacosConfigManager}，无需引入
 * nacos-spring-context 的 {@code @NacosConfigListener}。
 */
@Slf4j
@Component
public class DynamicRouteListener {

    private static final String DATA_ID = "gateway-routes.json";
    private static final String GROUP = "GATEWAY_GROUP";

    @Resource
    private NacosConfigManager nacosConfigManager;

    @Resource
    private RouteDefinitionWriter routeDefinitionWriter;

    @Resource
    private RouteDefinitionLocator routeDefinitionLocator;

    @Resource
    private ApplicationEventPublisher applicationEventPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Nacos 监听器使用独立单线程，避免阻塞配置通知线程 */
    private final Executor notifyExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nacos-route-listener");
        t.setDaemon(true);
        return t;
    });

    /**
     * 路由变更监听器（字段，保证 register 与 {@link #destroy()} 移除的是同一实例）。
     * Nacos {@code removeListener} 按监听器实例身份匹配。
     */
    private final Listener routeListener = new Listener() {
        @Override
        public Executor getExecutor() {
            return notifyExecutor;
        }

        @Override
        public void receiveConfigInfo(String config) {
            updateRoutes(config);
        }
    };

    @PostConstruct
    public void init() {
        try {
            ConfigService configService = nacosConfigManager.getConfigService();
            // 关键：单独 addListener 不会投递“当前”配置值，网关重启后初始动态路由会丢失。
            // 改用 getConfigAndSignListener：一次调用既拉取当前配置，又注册后续变更监听。
            String initialConfig = configService.getConfigAndSignListener(
                    DATA_ID, GROUP, 5000L, routeListener);
            log.info("动态路由监听已注册: dataId={}, group={}", DATA_ID, GROUP);
            if (initialConfig != null && !initialConfig.isBlank()) {
                updateRoutes(initialConfig);
                log.info("初始动态路由已加载: dataId={}", DATA_ID);
            } else {
                log.info("Nacos 暂无动态路由配置 (dataId={})，等待后续下发", DATA_ID);
            }
        } catch (NacosException e) {
            log.error("注册动态路由监听失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 用新配置替换现有动态路由。
     */
    private void updateRoutes(String config) {
        List<RouteDefinition> routes = parseRouteDefinitions(config);
        if (routes.isEmpty()) {
            log.warn("动态路由配置为空，已忽略本次更新");
            return;
        }

        // 1. 删除现有动态路由
        Mono<Void> deleteAll = routeDefinitionLocator.getRouteDefinitions()
                .map(RouteDefinition::getId)
                .flatMap(id -> routeDefinitionWriter.delete(Mono.just(id)))
                .then();

        // 2. 保存新路由
        Mono<Void> saveAll = Flux.fromIterable(routes)
                .flatMap(route -> routeDefinitionWriter.save(Mono.just(route)))
                .then();

        // 3. 发布刷新事件
        deleteAll.then(saveAll)
                .doOnSuccess(v -> {
                    applicationEventPublisher.publishEvent(new RefreshRoutesEvent(this));
                    log.info("动态路由已刷新，共 {} 条: {}", routes.size(),
                            routes.stream().map(RouteDefinition::getId).toList());
                })
                .doOnError(e -> log.error("动态路由刷新失败: {}", e.getMessage(), e))
                .subscribe();
    }

    /**
     * 解析 JSON 为路由定义列表。支持顶层数组或 { "routes": [...] } 结构。
     */
    private List<RouteDefinition> parseRouteDefinitions(String config) {
        if (config == null || config.isBlank()) {
            return List.of();
        }
        try {
            String trimmed = config.trim();
            if (trimmed.startsWith("[")) {
                return objectMapper.readValue(trimmed, new TypeReference<>() {
                });
            }
            return objectMapper.readTree(trimmed).has("routes")
                    ? objectMapper.convertValue(
                            objectMapper.readTree(trimmed).get("routes"),
                            new TypeReference<>() {
                            })
                    : objectMapper.readValue(trimmed, new TypeReference<>() {
                    });
        } catch (Exception e) {
            log.error("解析动态路由配置失败: {}", e.getMessage(), e);
            return List.of();
        }
    }

    @PreDestroy
    public void destroy() {
        try {
            nacosConfigManager.getConfigService()
                    .removeListener(DATA_ID, GROUP, routeListener);
        } catch (Exception ignored) {
            // 关闭阶段忽略
        }
    }
}
