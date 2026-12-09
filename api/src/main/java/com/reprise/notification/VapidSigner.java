package com.reprise.notification;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signs the VAPID header (RFC 8292) that tells a push service who is sending: an ES256 JWT whose
 * audience is the service's origin, plus the public key it verifies with.
 */
@Component
@RequiredArgsConstructor
class VapidSigner {

  /** Well inside the 24 hours RFC 8292 allows. */
  private static final Duration TOKEN_LIFETIME = Duration.ofHours(12);

  private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

  private final VapidKeys keys;
  private final VapidProperties properties;
  private final JsonMapper json = JsonMapper.builder().build();

  /** The {@code Authorization} header value for a request to {@code endpoint}. */
  String authorization(URI endpoint, Instant now) {
    if (!keys.enabled()) {
      throw new IllegalStateException("VAPID keys are not configured");
    }
    String header = encodeJson(Map.of("typ", "JWT", "alg", "ES256"));
    String claims =
        encodeJson(
            Map.of(
                "aud", origin(endpoint),
                "exp", now.plus(TOKEN_LIFETIME).getEpochSecond(),
                "sub", properties.subject().strip()));
    String signingInput = header + "." + claims;
    return "vapid t="
        + signingInput
        + "."
        + sign(signingInput)
        + ", k="
        + keys.publicKeyBase64Url();
  }

  private String encodeJson(Map<String, ?> value) {
    return BASE64URL.encodeToString(
        json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8));
  }

  private String sign(String signingInput) {
    try {
      Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
      signature.initSign(keys.privateKey());
      signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return BASE64URL.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("VAPID signing failed", e);
    }
  }

  private static String origin(URI endpoint) {
    String port = endpoint.getPort() == -1 ? "" : ":" + endpoint.getPort();
    return endpoint.getScheme() + "://" + endpoint.getHost() + port;
  }
}
