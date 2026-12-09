package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;

/**
 * Proves the CORS wiring end to end through a real preflight request against the security filter
 * chain, not by reading {@code WebConfig} back. Without {@code http.cors(...)} in {@code
 * SecurityConfig}, Spring Security never consults the {@code CorsConfigurationSource} that {@code
 * WebConfig} registers, so a preflight from an allowed origin returned 403 with no {@code
 * Access-Control-*} headers at all.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.cors.allowed-origins=https://allowed.example.com")
class CorsIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_echoAllowedOrigin_when_preflightFromConfiguredOrigin() throws Exception {
    // given / when
    MvcResult result =
        mockMvc
            .perform(
                options("/api/v1/probe")
                    .header(HttpHeaders.ORIGIN, "https://allowed.example.com")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andReturn();

    // then
    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        .isEqualTo("https://allowed.example.com");
  }

  @Test
  void should_notAllowCredentials_when_preflightSucceeds() throws Exception {
    // given / when: a bearer-token API sends the token in a header the client sets itself;
    // cookies and HTTP auth are never used, so credentialed CORS would only widen exposure
    MvcResult result =
        mockMvc
            .perform(
                options("/api/v1/probe")
                    .header(HttpHeaders.ORIGIN, "https://allowed.example.com")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andReturn();

    // then
    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
        .isNull();
  }

  @Test
  void should_refuseDisallowedOrigin_when_preflightFromUnknownOrigin() throws Exception {
    // given / when
    MvcResult result =
        mockMvc
            .perform(
                options("/api/v1/probe")
                    .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andReturn();

    // then
    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
  }
}
