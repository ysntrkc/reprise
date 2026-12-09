package com.reprise.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * The digest primitive itself, tested where it lives. {@code TokenHasherTest} still owns everything
 * about credentials — that they are 64 hex characters wide because the column is {@code char(64)},
 * that the algorithm is the NIST vector and not a same-width substitute — because those are facts
 * about the credential columns rather than about hashing.
 */
class HexDigestTest {

  @Test
  void should_produceTheKnownSha256Digest_when_valueIsHashed() {
    // given / when / then: the NIST vector for SHA-256("abc")
    assertThat(HexDigest.sha256Hex("abc"))
        .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  }

  @Test
  void should_returnTheSameDigest_when_valueIsHashedTwice() {
    // given / when / then: every caller here looks a value up by its digest, so hashing must be
    // deterministic across calls and across JVMs
    assertThat(HexDigest.sha256Hex("same")).isEqualTo(HexDigest.sha256Hex("same"));
  }
}
