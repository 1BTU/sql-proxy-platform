package com.example.dmdatabaseapi.config;

import com.example.dmdatabaseapi.service.TokenUsageService;
import com.example.dmdatabaseapi.service.TokenIpPolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.time.Instant;

/** Runs before JSON binding, so authenticated malformed requests are failures too. */
@Component
public class QueryUsageInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(QueryUsageInterceptor.class);
    private static final String KEY = QueryUsageInterceptor.class.getName();
    private final TokenUsageService usage;
    private final TokenIpPolicy ipPolicy;
    private record Attempt(TokenUsageService.Identity identity, Instant startedAt, String ip) {}

    public QueryUsageInterceptor(TokenUsageService usage, TokenIpPolicy ipPolicy) { this.usage = usage; this.ipPolicy = ipPolicy; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/query");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws java.io.IOException {
        if ("POST".equals(request.getMethod())) {
            Attempt attempt;
            try {
                var identity = usage.identify(request.getHeader("Authorization")).orElse(null);
                if (identity == null) return true;
                attempt = new Attempt(identity, Instant.now(), TokenIpPolicy.clientIp(request));
                if (ipPolicy.allows(identity.tokenId(), attempt.ip())) {
                    request.setAttribute(KEY, attempt);
                    return true;
                }
            } catch (RuntimeException e) {
                // Access control must fail closed, independently of best-effort statistics.
                log.error("Token access check failed", e);
                response.setStatus(503);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":503,\"message\":\"访问校验暂不可用，请稍后重试\"}");
                return false;
            }
            record(attempt, false, true);
            response.setStatus(403);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":403,\"message\":\"当前来源 IP 不在此 Token 的白名单中\"}");
            return false;
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (request.getAttribute(KEY) instanceof Attempt attempt) {
            request.removeAttribute(KEY);
            record(attempt, ex == null && response.getStatus() >= 200 && response.getStatus() < 300, false);
        }
    }

    private void record(Attempt attempt, boolean success, boolean denied) {
        try { usage.record(attempt.identity(), attempt.startedAt(), success, attempt.ip(), denied); }
        catch (RuntimeException e) { log.warn("Token usage write failed: tokenId={}; query response is unaffected", attempt.identity().tokenId(), e); }
    }
}
