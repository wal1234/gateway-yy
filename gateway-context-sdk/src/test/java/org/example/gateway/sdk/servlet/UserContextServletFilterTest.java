package org.example.gateway.sdk.servlet;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.UserContextConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link UserContextServletFilter} 单元测试。
 */
class UserContextServletFilterTest {

    private final UserContextServletFilter filter = new UserContextServletFilter();

    @AfterEach
    void tearDown() {
        // 确保测试间无残留
        ServletUserContextHolder.clear();
    }

    @Test
    void doFilter_setsContextDuringRequest_andClearsAfter() throws IOException, ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(UserContextConstants.HEADER_USER_ID, "2002");
        request.addHeader(UserContextConstants.HEADER_USER_NAME, "bob");
        request.addHeader(UserContextConstants.HEADER_USER_ROLES, "USER,OPERATOR");
        request.addHeader(UserContextConstants.HEADER_USER_PERMISSIONS, "order:write");

        AtomicReference<UserContext> seenDuringRequest = new AtomicReference<>();
        FilterChain chain = mock(FilterChain.class);
        doAnswer(inv -> {
            seenDuringRequest.set(ServletUserContextHolder.get());
            return null;
        }).when(chain).doFilter(any(), any());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        // 链执行期间上下文已就位
        UserContext ctx = seenDuringRequest.get();
        assertNotNull(ctx);
        assertEquals(2002L, ctx.userId());
        assertEquals("bob", ctx.username());
        assertEquals(java.util.List.of("USER", "OPERATOR"), ctx.roles());
        assertEquals(java.util.List.of("order:write"), ctx.permissions());
        // finally 清理，防止线程池串号
        assertNull(ServletUserContextHolder.get());
        verify(chain).doFilter(any(), any());
    }

    @Test
    void doFilter_clearsContextEvenWhenChainThrows() throws IOException, ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(UserContextConstants.HEADER_USER_ID, "3003");

        FilterChain chain = mock(FilterChain.class);
        doThrow(new ServletException("boom")).when(chain).doFilter(any(), any());

        assertThrows(ServletException.class,
                () -> filter.doFilter(request, new MockHttpServletResponse(), chain));

        // 异常路径下 finally 仍应清理
        assertNull(ServletUserContextHolder.get());
    }

    @Test
    void doFilter_nonHttpRequest_passesThroughWithoutSettingContext() throws IOException, ServletException {
        jakarta.servlet.ServletRequest nonHttp = mock(jakarta.servlet.ServletRequest.class);
        jakarta.servlet.ServletResponse response = mock(jakarta.servlet.ServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(nonHttp, response, chain);

        verify(chain).doFilter(eq(nonHttp), eq(response));
        // 非 HTTP 请求不设置上下文
        assertNull(ServletUserContextHolder.get());
    }
}
