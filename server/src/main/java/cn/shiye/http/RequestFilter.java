package cn.shiye.http;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RequestFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestFilter.class);
    private final Set<String> origins;

    public RequestFilter(@Value("${shiye.origins}") String[] origins) {
        this.origins = Set.copyOf(Arrays.asList(origins));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String id = UUID.randomUUID().toString();
        long start = System.nanoTime();
        res.setHeader("X-Request-Id", id);
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        res.setHeader("X-Frame-Options", "SAMEORIGIN");
        boolean api = req.getRequestURI().startsWith("/api/");
        if (api) res.setHeader("Cache-Control", "no-store");
        try {
            // 写请求限定浏览器来源。设备访问范围仍由防火墙或反向代理控制。
            if (!Set.of("GET", "HEAD").contains(req.getMethod()) &&
                    (!origins.contains(Objects.toString(req.getHeader("Origin"), "")) ||
                    !"1".equals(req.getHeader("X-Shiye-Write")))) {
                res.setStatus(403);
                res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("""
                    {"code":"ORIGIN_DENIED","message":"写入来源未获允许","requestId":"%s"}
                    """.formatted(id));
                return;
            }
            chain.doFilter(req, res);
        } finally {
            if (api) log.info("{} {} status={} ms={} request={}", req.getMethod(), req.getRequestURI(),
                    res.getStatus(), (System.nanoTime() - start) / 1_000_000, id);
        }
    }
}
