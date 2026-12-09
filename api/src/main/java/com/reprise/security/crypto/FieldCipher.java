package com.reprise.security.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class FieldCipher {

  private static final byte FORMAT = 1;
  private static final int IV_LENGTH = 12;
  private static final int TAG_LENGTH = 16;

  private final EncryptionProperties properties;
  private final SecureRandom random = new SecureRandom();

  public byte[] encrypt(String plaintext) {
    if (plaintext == null) {
      return null;
    }
    byte[] iv = new byte[IV_LENGTH];
    random.nextBytes(iv);
    try {
      int keyId = properties.activeKeyId();
      byte[] encrypted =
          newCipher(Cipher.ENCRYPT_MODE, keyId, iv)
              .doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.allocate(2 + IV_LENGTH + encrypted.length)
          .put(FORMAT)
          .put((byte) keyId)
          .put(iv)
          .put(encrypted)
          .array();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Field encryption failed");
    }
  }

  public String decrypt(byte[] envelope) {
    if (envelope == null) {
      return null;
    }
    if (envelope.length < 2 + IV_LENGTH + TAG_LENGTH || envelope[0] != FORMAT) {
      throw new FieldDecryptionException();
    }
    int keyId = Byte.toUnsignedInt(envelope[1]);
    if (!properties.keys().containsKey(keyId)) {
      throw new FieldDecryptionException();
    }
    byte[] iv = Arrays.copyOfRange(envelope, 2, 2 + IV_LENGTH);
    byte[] encrypted = Arrays.copyOfRange(envelope, 2 + IV_LENGTH, envelope.length);
    try {
      byte[] plaintext = newCipher(Cipher.DECRYPT_MODE, keyId, iv).doFinal(encrypted);
      return new String(plaintext, StandardCharsets.UTF_8);
    } catch (GeneralSecurityException e) {
      throw new FieldDecryptionException();
    }
  }

  private Cipher newCipher(int mode, int keyId, byte[] iv) throws GeneralSecurityException {
    byte[] key = Base64.getDecoder().decode(properties.keys().get(keyId));
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
    return cipher;
  }
}
