package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class SecurityBeansTest {

  private final PasswordEncoder encoder = new SecurityBeans().passwordEncoder();

  @Test
  void should_applyBcryptCostTwelve_when_passwordIsEncoded() {
    // given / when
    String hash = encoder.encode("correct horse battery staple");

    // then: the cost is encoded in the hash, so a silent downgrade to the default 10 shows here
    assertThat(hash).startsWith("$2a$12$");
  }

  @Test
  void should_acceptOnlyTheOriginalPassword_when_hashIsVerified() {
    // given
    String hash = encoder.encode("correct horse battery staple");

    // when / then
    assertThat(encoder.matches("correct horse battery staple", hash)).isTrue();
    assertThat(encoder.matches("Correct horse battery staple", hash)).isFalse();
  }

  @Test
  void should_produceDifferentHashes_when_theSamePasswordIsEncodedTwice() {
    // given / when / then: a per-hash salt is what stops one rainbow table serving every user
    assertThat(encoder.encode("same password")).isNotEqualTo(encoder.encode("same password"));
  }
}
