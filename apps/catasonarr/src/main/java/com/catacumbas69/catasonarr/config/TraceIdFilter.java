package com.catacumbas69.catasonarr.config;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Every answer carries its OpenTelemetry trace id in {@code X-Trace-Id} (orch.md decision 129), so the page's error
 * card can show it and open the request in Grafana (Tempo, and from there its logs in Loki). The pod's OpenTelemetry
 * agent makes the trace; without the agent (run from the IDE) there is none and no header.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class TraceIdFilter extends OncePerRequestFilter {

    /** The header. */
    public static final String HEADER = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SpanContext span = Span.current().getSpanContext();
        if (span.isValid()) {
            response.setHeader(HEADER, span.getTraceId());
        }
        chain.doFilter(request, response);
    }
}
