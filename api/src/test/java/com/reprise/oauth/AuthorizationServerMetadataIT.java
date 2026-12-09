package com.reprise.oauth;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;

@AutoConfigureMockMvc
class AuthorizationServerMetadataIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;

  @Test
  void should_publishRfc8414Metadata_when_anonymous() throws Exception {
    // Given: the test profile's issuer http://localhost:8080
    // When / Then
    mvc.perform(get("/.well-known/oauth-authorization-server"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "max-age=300"))
        .andExpect(jsonPath("$.issuer").value("http://localhost:8080"))
        .andExpect(
            jsonPath("$.authorization_endpoint")
                .value("http://localhost:8080/api/v1/oauth/authorize"))
        .andExpect(jsonPath("$.token_endpoint").value("http://localhost:8080/api/v1/oauth/token"))
        .andExpect(jsonPath("$.response_types_supported[0]").value("code"))
        .andExpect(jsonPath("$.grant_types_supported.length()").value(2))
        .andExpect(jsonPath("$.code_challenge_methods_supported[0]").value("S256"))
        .andExpect(jsonPath("$.code_challenge_methods_supported.length()").value(1))
        .andExpect(jsonPath("$.token_endpoint_auth_methods_supported[0]").value("none"))
        .andExpect(jsonPath("$.token_endpoint_auth_methods_supported.length()").value(1))
        .andExpect(jsonPath("$.client_id_metadata_document_supported").value(true))
        .andExpect(jsonPath("$.authorization_response_iss_parameter_supported").value(true))
        .andExpect(jsonPath("$.scopes_supported", hasItem("offline_access")))
        .andExpect(jsonPath("$.scopes_supported", not(hasItem("symptoms:read"))))
        .andExpect(jsonPath("$.scopes_supported.length()").value(11));
  }
}
