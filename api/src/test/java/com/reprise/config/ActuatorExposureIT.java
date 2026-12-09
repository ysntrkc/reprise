package com.reprise.config;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;

/**
 * Management exposure and the security chain have to agree: an endpoint listed in {@code
 * management.endpoints.web.exposure.include} but denied by the chain is a configuration lie.
 * Prometheus is reachable — the API-endpoints document scopes it to the internal network, which
 * Caddy enforces in production by simply not routing {@code /actuator}.
 */
// Boot disables metrics export in tests by default; without this the endpoint 404s
// regardless of what the security chain says, and the test would prove nothing.
@AutoConfigureMetrics
@AutoConfigureMockMvc
class ActuatorExposureIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_serveHealthProbes_when_calledAnonymously() throws Exception {
    // given / when / then: the container healthcheck depends on this
    mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
    mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
  }

  @Test
  void should_servePrometheusMetrics_when_calledAnonymously() throws Exception {
    // given / when / then: exposed and permitted, or not exposed at all — never half of each
    mockMvc
        .perform(get("/actuator/prometheus"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("jvm_")));
  }
}
