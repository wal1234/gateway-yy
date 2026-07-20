package org.example.gateway.test;

import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.result.view.ViewResolver;

import java.util.List;

/**
 * 测试公用工具：构造响应式 MockExchange、从 {@link ServerResponse} 抽取响应体字符串。
 *
 * <p>本类位于 test 源码集，依赖 spring-boot-starter-test 提供的
 * {@code MockServerHttpRequest} / {@code MockServerWebExchange}（spring-test）。
 */
public final class TestSupport {

    private TestSupport() {
    }

    /** 构造 GET 请求的 MockExchange。 */
    public static MockServerWebExchange get(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
    }

    /**
     * 将 {@link ServerResponse} 写入一个临时 MockExchange 并取出响应体字符串。
     *
     * <p>{@code ServerResponse} 只有在被 {@code writeTo(exchange, context)} 后才产生响应体，
     * 因此这里构造一个最小化的 {@link ServerResponse.Context}（仅提供消息写器）。
     */
    public static String body(ServerResponse response) {
        ServerCodecConfigurer codecs = ServerCodecConfigurer.create();
        ServerResponse.Context context = new ServerResponse.Context() {
            @Override
            public List<HttpMessageWriter<?>> messageWriters() {
                return codecs.getWriters();
            }

            @Override
            public List<ViewResolver> viewResolvers() {
                return List.of();
            }
        };
        MockServerWebExchange exchange = get("/");
        response.writeTo(exchange, context).block();
        return exchange.getResponse().getBodyAsString().block();
    }
}
