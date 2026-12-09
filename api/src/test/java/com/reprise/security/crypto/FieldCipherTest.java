package com.reprise.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

class FieldCipherTest {

  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

  private final FieldCipher cipher = new FieldCipher(new EncryptionProperties(1, Map.of(1, KEY)));

  @Test
  void should_roundTripUnicodeText_when_encrypted() {
    // Given
    String plaintext = "Sol diz ağrısı after squats";

    // When
    byte[] envelope = cipher.encrypt(plaintext);

    // Then
    assertThat(envelope[0]).isEqualTo((byte) 1);
    assertThat(envelope[1]).isEqualTo((byte) 1);
    assertThat(cipher.decrypt(envelope)).isEqualTo(plaintext);
    assertThat(new String(envelope, StandardCharsets.UTF_8)).doesNotContain(plaintext);
  }

  @Test
  void should_useDifferentIv_when_theSameTextIsEncryptedTwice() {
    // Given / When
    byte[] first = cipher.encrypt("same description");
    byte[] second = cipher.encrypt("same description");

    // Then
    assertThat(first).isNotEqualTo(second);
    assertThat(first).startsWith((byte) 1, (byte) 1);
    assertThat(second).startsWith((byte) 1, (byte) 1);
  }

  @Test
  void should_rejectTheEnvelope_when_itsTagIsChanged() {
    // Given
    byte[] envelope = cipher.encrypt("private description");
    envelope[envelope.length - 1] ^= 1;

    // When / Then
    assertThatThrownBy(() -> cipher.decrypt(envelope))
        .isInstanceOf(FieldDecryptionException.class)
        .hasMessage("Encrypted field could not be read")
        .hasNoCause();
  }

  @Test
  void should_rejectTheEnvelope_when_itsKeyIdIsUnknown() {
    // Given
    byte[] envelope = cipher.encrypt("private description");
    envelope[1] = 9;

    // When / Then
    assertThatThrownBy(() -> cipher.decrypt(envelope)).isInstanceOf(FieldDecryptionException.class);
  }

  @Test
  void should_rejectTheEnvelope_when_itsFormatIsUnknownOrTruncated() {
    // Given
    byte[] envelope = cipher.encrypt("private description");
    envelope[0] = 2;

    // When / Then
    assertThatThrownBy(() -> cipher.decrypt(envelope)).isInstanceOf(FieldDecryptionException.class);
    assertThatThrownBy(() -> cipher.decrypt(new byte[] {1, 1}))
        .isInstanceOf(FieldDecryptionException.class);
  }

  @Test
  void should_keepNull_when_convertedInEitherDirection() {
    // Given / When / Then
    assertThat(cipher.encrypt(null)).isNull();
    assertThat(cipher.decrypt(null)).isNull();
  }

  @Test
  void should_decryptAnOldKey_when_aNewKeyIsActive() {
    // Given
    byte[] oldEnvelope = cipher.encrypt("old symptom");
    byte[] nextBytes = new byte[32];
    Arrays.fill(nextBytes, (byte) 7);
    String nextKey = Base64.getEncoder().encodeToString(nextBytes);
    FieldCipher rotated = new FieldCipher(new EncryptionProperties(2, Map.of(1, KEY, 2, nextKey)));

    // When / Then
    assertThat(rotated.decrypt(oldEnvelope)).isEqualTo("old symptom");
    assertThat(rotated.encrypt("new symptom")[1]).isEqualTo((byte) 2);
  }
}
