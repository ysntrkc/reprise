package com.reprise.security.crypto;

import java.util.Base64;
import java.util.Map;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.encryption")
public record EncryptionProperties(
    @NotNull Integer activeKeyId, @NotEmpty Map<Integer, String> keys) {

  public EncryptionProperties {
    validateActiveKey(activeKeyId, keys);
    keys = Map.copyOf(keys);
  }

  private static void validateActiveKey(Integer activeKeyId, Map<Integer, String> keys) {
    if (activeKeyId == null) {
      throw new IllegalArgumentException("active key id is required");
    }
    if (keys == null || keys.isEmpty()) {
      throw new IllegalArgumentException("at least one encryption key is required");
    }
    if (!keys.containsKey(activeKeyId)) {
      throw new IllegalArgumentException("active key id has no configured key");
    }
    keys.entrySet().forEach(EncryptionProperties::validateKey);
  }

  private static void validateKey(Map.Entry<Integer, String> entry) {
    Integer id = entry.getKey();
    if (id == null || id < 0 || id > 255) {
      throw new IllegalArgumentException("encryption key id must fit one byte");
    }
    if (entry.getValue() == null) {
      throw new IllegalArgumentException("encryption key is required");
    }
    byte[] decoded;
    try {
      decoded = Base64.getDecoder().decode(entry.getValue());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("encryption key is not valid base64");
    }
    if (decoded.length != 32) {
      throw new IllegalArgumentException("encryption key must decode to 32 bytes");
    }
  }

  @Override
  public String toString() {
    return "EncryptionProperties[activeKeyId=%s, keys=****]".formatted(activeKeyId);
  }
}
