package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.reprise.security.crypto.EncryptionProperties;

class EncryptionPropertiesTest {

  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(BindEncryptionProperties.class);

  @EnableConfigurationProperties(EncryptionProperties.class)
  static class BindEncryptionProperties {}

  @Test
  void should_bindTheActiveKey_when_configurationIsValid() {
    // Given / When
    runner
        .withPropertyValues("app.encryption.active-key-id=1", "app.encryption.keys.1=" + KEY)
        .run(
            context -> {
              // Then
              assertThat(context).hasNotFailed();
              assertThat(context.getBean(EncryptionProperties.class).activeKeyId()).isEqualTo(1);
              assertThat(context.getBean(EncryptionProperties.class).keys()).containsEntry(1, KEY);
            });
  }

  @Test
  void should_failStartup_when_theActiveIdIsMissingOrHasNoKey() {
    // Given / When / Then
    expectFailure("active key id is required", "app.encryption.keys.1=" + KEY);
    expectFailure(
        "active key id has no configured key",
        "app.encryption.active-key-id=2",
        "app.encryption.keys.1=" + KEY);
  }

  @Test
  void should_failStartup_when_aKeyIsNotExactly32Bytes() {
    // Given
    String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

    // When / Then
    expectFailure(
        "encryption key must decode to 32 bytes",
        "app.encryption.active-key-id=1",
        "app.encryption.keys.1=" + shortKey);
  }

  @Test
  void should_failStartup_when_aKeyIsNotBase64() {
    // Given / When / Then
    expectFailure(
        "encryption key is not valid base64",
        "app.encryption.active-key-id=1",
        "app.encryption.keys.1=not-base64");
  }

  @Test
  void should_maskEveryKeyAndNameEveryComponent_when_rendered() {
    // Given
    EncryptionProperties properties = new EncryptionProperties(1, Map.of(1, KEY));

    // When / Then
    RecordRendering.assertRendersEveryComponent(properties, Set.of("keys"));
    assertThat(properties.toString()).contains("activeKeyId=1", "keys=****").doesNotContain(KEY);
  }

  @Test
  void should_notChangeKeys_when_sourceMapIsMutatedAfterConstruction() {
    // Given
    Map<Integer, String> source = new HashMap<>();
    source.put(1, KEY);
    EncryptionProperties properties = new EncryptionProperties(1, source);

    // When
    source.put(2, KEY);

    // Then
    assertThat(properties.keys()).containsOnlyKeys(1);
  }

  @Test
  void should_throwUnsupportedOperationException_when_mutatingKeys() {
    // Given
    EncryptionProperties properties = new EncryptionProperties(1, Map.of(1, KEY));

    // When // Then
    Map<Integer, String> keys = properties.keys();
    assertThatThrownBy(() -> keys.put(2, KEY)).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void should_acceptKeyIds_when_idsAreZeroAndTwoHundredFiftyFive() {
    // Given
    Map<Integer, String> zeroKeyMap = Map.of(0, KEY);
    Map<Integer, String> maxKeyMap = Map.of(255, KEY);
    Map<Integer, String> bothKeysMap = Map.of(0, KEY, 255, KEY);

    // When
    EncryptionProperties propertiesZero = new EncryptionProperties(0, zeroKeyMap);
    EncryptionProperties propertiesMax = new EncryptionProperties(255, maxKeyMap);
    EncryptionProperties propertiesBoth = new EncryptionProperties(0, bothKeysMap);

    // Then
    assertThat(propertiesZero.keys()).containsEntry(0, KEY);
    assertThat(propertiesMax.keys()).containsEntry(255, KEY);
    assertThat(propertiesBoth.keys()).containsKeys(0, 255);
  }

  @Test
  void should_throwIllegalArgumentException_when_keyIdIsOutsideZeroToTwoHundredFiftyFive() {
    // Given
    Map<Integer, String> negativeKeyMap = Map.of(-1, KEY);
    Map<Integer, String> overflowKeyMap = Map.of(256, KEY);

    // When // Then
    assertThatThrownBy(() -> new EncryptionProperties(-1, negativeKeyMap))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("encryption key id must fit one byte");

    assertThatThrownBy(() -> new EncryptionProperties(256, overflowKeyMap))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("encryption key id must fit one byte");
  }

  private void expectFailure(String message, String... values) {
    runner
        .withPropertyValues(values)
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(message);
            });
  }
}
