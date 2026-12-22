package com.example.deliveryService;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import java.io.IOException;

@Component
public class AccessLogFilter implements Filter {
    private static final Logger log = LoggerFactory.getLogger(AccessLogFilter.class);

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null) ip = request.getRemoteAddr();

        MDC.put("http_method", request.getMethod());
        MDC.put("http_url", request.getRequestURI());
        MDC.put("client_ip", ip);

        try {
            log.info("Incoming HTTP request: {} {} from {}", request.getMethod(), request.getRequestURI(), ip);
            chain.doFilter(req, res);
        } finally {
            MDC.clear();
        }
    }
}
