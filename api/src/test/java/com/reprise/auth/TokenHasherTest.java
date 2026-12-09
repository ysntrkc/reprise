package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class TokenHasherTest {

  @Test
  void should_produceSixtyFourHexCharacters_when_valueIsHashed() {
    // given / when
    String digest = TokenHasher.sha256Hex("a-raw-token");

    // then: the column is char(64), so a digest of any other width would be silently padded
    assertThat(digest).hasSize(64).matches("[0-9a-f]{64}");
  }

  @Test
  void should_produceTheKnownSha256Digest_when_valueIsHashed() {
    // given / when / then: the NIST vector for SHA-256("abc"). Digests are persisted in the
    // char(64) credential columns and matched by equality on the next read, so swapping the
    // algorithm would leave every stored token unredeemable without failing anything else here:
    // SHA3-256 and SHA-512/256 are both 32 bytes and satisfy every other assertion in this class.
    assertThat(TokenHasher.sha256Hex("abc"))
        .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  }

  @Test
  void should_returnTheSameDigest_when_valueIsHashedTwice() {
    // given / when / then: lookup is by digest, so hashing must be deterministic
    assertThat(TokenHasher.sha256Hex("same")).isEqualTo(TokenHasher.sha256Hex("same"));
  }

  @Test
  void should_returnDifferentDigests_when_valuesDiffer() {
    // given / when / then
    assertThat(TokenHasher.sha256Hex("one")).isNotEqualTo(TokenHasher.sha256Hex("two"));
  }

  @Test
  void should_produceUnpredictableTokens_when_generatedRepeatedly() {
    // given / when
    var tokens =
        IntStream.range(0, 1_000)
            .mapToObj(i -> TokenHasher.newRawToken())
            .collect(Collectors.toSet());

    // then: a collision here would mean two users share a credential
    assertThat(tokens).hasSize(1_000);
  }

  @Test
  void should_produceUrlSafeTokens_when_generated() {
    // given / when / then: the reset token travels in a link, so + / and = would need escaping
    assertThat(TokenHasher.newRawToken()).matches("[A-Za-z0-9_-]{43}");
  }
}
