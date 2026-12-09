package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PkceTest {

  private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
  private static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

  @Test
  void should_verify_when_rfc7636AppendixBExample() {
    // Given / When / Then
    assertThat(Pkce.verifies(VERIFIER, CHALLENGE)).isTrue();
  }

  @Test
  void should_refuse_when_verifierTooShortOrBadChars() {
    // Given / When / Then
    assertThat(Pkce.verifies("short", CHALLENGE)).isFalse();
    assertThat(Pkce.verifies("a".repeat(129), CHALLENGE)).isFalse();
    assertThat(Pkce.verifies(VERIFIER.substring(0, 42) + "!", CHALLENGE)).isFalse();
    assertThat(Pkce.verifies(null, CHALLENGE)).isFalse();
    assertThat(Pkce.verifies(VERIFIER, null)).isFalse();
  }

  @Test
  void should_refuse_when_mismatch() {
    // Given / When / Then
    assertThat(Pkce.verifies("A".repeat(43), CHALLENGE)).isFalse();
  }
}
