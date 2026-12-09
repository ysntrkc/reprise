package com.reprise.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;

/**
 * Proves the trace id runs through the real filter chain — including requests the security chain
 * rejects, which is exactly where a user is most likely to quote a trace id back.
 */
@AutoConfigureMockMvc
class TraceIdIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_stampEveryResponseWithARequestId_when_noneWasSent() throws Exception {
    // given / when / then: even a denied request carries the id, because the filter runs
    // before the security chain
    mockMvc.perform(get("/api/v1/anything")).andExpect(header().exists("X-Request-Id"));
  }

  @Test
  void should_echoTheCallersRequestId_when_oneWasSent() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/actuator/health").header("X-Request-Id", "user-report-42"))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Request-Id", "user-report-42"));
  }
}
