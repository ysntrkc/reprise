package com.reprise.oauth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

/**
 * RFC 8414 authorization-server metadata, public and cacheable for five minutes.
 *
 * <p>Hidden from the OpenAPI document: an RFC 6749/8414 protocol endpoint for third-party clients,
 * documented in docs/reprise-api-endpoints.md and not part of the app's REST contract.
 */
@Hidden
@RestController
@RequiredArgsConstructor
class AuthorizationServerMetadataController {

  private final OAuthProperties properties;

  @GetMapping("/.well-known/oauth-authorization-server")
  ResponseEntity<Map<String, Object>> metadata() {
    String issuer = properties.issuerString();
    List<String> scopes = new ArrayList<>(GrantableScopes.wireNames());
    scopes.add("offline_access");
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("issuer", issuer);
    map.put("authorization_endpoint", issuer + "/api/v1/oauth/authorize");
    map.put("token_endpoint", issuer + "/api/v1/oauth/token");
    map.put("response_types_supported", List.of("code"));
    map.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
    map.put("code_challenge_methods_supported", List.of("S256"));
    map.put("token_endpoint_auth_methods_supported", List.of("none"));
    map.put("client_id_metadata_document_supported", true);
    map.put("authorization_response_iss_parameter_supported", true);
    map.put("scopes_supported", scopes);
    return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(300))).body(map);
  }
}
