package com.reprise.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

  private final TraceIdFilter filter = new TraceIdFilter();

  private String runAndCaptureMdc(MockHttpServletRequest request, MockHttpServletResponse response)
      throws ServletException, IOException {
    AtomicReference<String> seenByHandler = new AtomicReference<>();
    FilterChain chain = (req, res) -> seenByHandler.set(MDC.get("traceId"));
    filter.doFilter(request, response, chain);
    return seenByHandler.get();
  }

  @Test
  void should_exposeTraceIdToTheChainAndClearItAfter_when_requestCarriesNoHeader()
      throws Exception {
    // given
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/probe");
    MockHttpServletResponse response = new MockHttpServletResponse();

    // when
    String duringChain = runAndCaptureMdc(request, response);

    // then: the id existed exactly while the request was being handled — a leaked MDC entry
    // would attach this request's id to unrelated log lines from the pooled thread
    assertThat(duringChain).isNotBlank();
    assertThat(MDC.get("traceId")).isNull();
  }

  @Test
  void should_echoTheGeneratedTraceIdOnTheResponse_when_requestCarriesNoHeader() throws Exception {
    // given
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/probe");
    MockHttpServletResponse response = new MockHttpServletResponse();

    // when
    String duringChain = runAndCaptureMdc(request, response);

    // then: the client learns the id it can quote in a report
    assertThat(response.getHeader("X-Request-Id")).isEqualTo(duringChain);
  }

  @Test
  void should_honourTheInboundRequestId_when_valueIsSafe() throws Exception {
    // given: an upstream proxy or the PWA already assigned an id
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/probe");
    request.addHeader("X-Request-Id", "pwa-018f5b10-77");
    MockHttpServletResponse response = new MockHttpServletResponse();

    // when
    String duringChain = runAndCaptureMdc(request, response);

    // then
    assertThat(duringChain).isEqualTo("pwa-018f5b10-77");
    assertThat(response.getHeader("X-Request-Id")).isEqualTo("pwa-018f5b10-77");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "id with spaces",
        "id\nwith-newline",
        "<script>alert(1)</script>",
        "x123456789012345678901234567890123456789012345678901234567890123456789"
      })
  void should_replaceTheInboundRequestId_when_valueIsUnsafe(String hostile) throws Exception {
    // given: header values land in log lines verbatim, so anything outside a strict
    // allow-list is replaced rather than trusted
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/probe");
    request.addHeader("X-Request-Id", hostile);
    MockHttpServletResponse response = new MockHttpServletResponse();

    // when
    String duringChain = runAndCaptureMdc(request, response);

    // then
    assertThat(duringChain).isNotEqualTo(hostile).matches("[A-Za-z0-9-]{12}");
  }
}
