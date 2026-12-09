package com.reprise.common.web;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request the trace id that the error responses and the production log pattern both
 * reference. The id lives in the {@code traceId} MDC key for exactly the duration of the request —
 * {@code ProblemDetailsFactory} reads it into RFC 9457 bodies and {@code application-prod.yml}
 * writes it into every JSON log line — and is echoed on {@code X-Request-Id} so the client can
 * quote it. An inbound {@code X-Request-Id} is honoured when it passes a strict allow-list;
 * anything else is replaced, because header values land in log lines verbatim.
 *
 * <p>Ordered before everything else, security included: the requests the security chain rejects are
 * precisely the ones a user is most likely to report.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class TraceIdFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Request-Id";
  private static final String MDC_KEY = "traceId";
  private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
  private static final int GENERATED_LENGTH = 12;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String traceId = resolve(request.getHeader(HEADER));
    MDC.put(MDC_KEY, traceId);
    response.setHeader(HEADER, traceId);
    try {
      filterChain.doFilter(request, response);
    } finally {
      // The servlet thread is pooled: a leaked entry would attach this request's id
      // to unrelated log lines from whatever request the thread serves next.
      MDC.remove(MDC_KEY);
    }
  }

  private static String resolve(String inbound) {
    if (inbound != null && SAFE_ID.matcher(inbound).matches()) {
      return inbound;
    }
    return UUID.randomUUID().toString().substring(0, GENERATED_LENGTH);
  }
}
