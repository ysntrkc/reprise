package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class VapidSignerTest {

  private static final Instant NOW = Instant.parse("2026-10-21T10:00:00Z");

  private final JsonMapper json = JsonMapper.builder().build();
  private VapidProperties properties;
  private VapidSigner signer;

  @BeforeEach
  void setUp() throws Exception {
    KeyPair pair = VapidTestKeys.generate();
    properties = VapidTestKeys.properties(pair);
    signer = new VapidSigner(new VapidKeys(properties), properties);
  }

  @Test
  void should_signAJwtThatVerifiesWithThePublicKey_when_authorizingARequest() throws Exception {
    // given
    URI endpoint = URI.create("https://fcm.googleapis.com/fcm/send/abc123");

    // when
    String header = signer.authorization(endpoint, NOW);

    // then: "vapid t=<jwt>, k=<public key>", the key being the one that was configured
    assertThat(header).startsWith("vapid t=").contains(", k=" + properties.publicKey());
    String jwt = header.substring("vapid t=".length(), header.indexOf(", k="));
    String[] parts = jwt.split("\\.");
    assertThat(parts).hasSize(3);

    Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
    verifier.initVerify(EcKeys.publicKey(VapidTestKeys.decode(properties.publicKey())));
    verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

    JsonNode head = json.readTree(Base64.getUrlDecoder().decode(parts[0]));
    assertThat(head.get("alg").asString()).isEqualTo("ES256");
    assertThat(head.get("typ").asString()).isEqualTo("JWT");
    JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(parts[1]));
    assertThat(claims.get("aud").asString()).isEqualTo("https://fcm.googleapis.com");
    assertThat(claims.get("sub").asString()).isEqualTo(VapidTestKeys.SUBJECT);
    long exp = claims.get("exp").asLong();
    assertThat(exp).isGreaterThan(NOW.getEpochSecond());
    assertThat(exp).isLessThanOrEqualTo(NOW.plus(Duration.ofHours(24)).getEpochSecond());
  }

  @Test
  void should_useTheOriginOfTheEndpointAsAudience_when_itCarriesAPort() throws Exception {
    // given
    URI endpoint = URI.create("https://push.example.test:8443/wpush/v2/token");

    // when
    String header = signer.authorization(endpoint, NOW);

    // then
    String payload = header.substring("vapid t=".length()).split("\\.")[1];
    JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(payload));
    assertThat(claims.get("aud").asString()).isEqualTo("https://push.example.test:8443");
  }

  @Test
  void should_refuse_when_noKeysAreConfigured() {
    // given
    VapidProperties blank = new VapidProperties("", "", "");
    VapidSigner disabled = new VapidSigner(new VapidKeys(blank), blank);

    // when / then
    assertThatThrownBy(
            () -> disabled.authorization(URI.create("https://fcm.googleapis.com/x"), NOW))
        .isInstanceOf(IllegalStateException.class);
  }
}
