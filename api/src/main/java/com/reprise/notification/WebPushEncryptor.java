package com.reprise.notification;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Message encryption for Web Push (RFC 8291, the {@code aes128gcm} content coding of RFC 8188), on
 * the JDK's own ECDH, HMAC-SHA256 and AES-GCM. The body is one record:
 *
 * <pre>
 *   salt(16) || record size uint32 (4096) || key id length (65) || sender point(65) || ciphertext
 * </pre>
 */
@Component
class WebPushEncryptor {

  static final int RECORD_SIZE = 4096;
  private static final int SALT_LENGTH = 16;
  private static final int TAG_LENGTH = 16;

  /** The record holds the plaintext, one delimiter byte and the GCM tag. */
  static final int MAX_PLAINTEXT = RECORD_SIZE - 1 - TAG_LENGTH;

  private static final byte[] KEY_INFO_PREFIX =
      "WebPush: info\0".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] CEK_INFO =
      "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] NONCE_INFO =
      "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII);

  private final SecureRandom random = new SecureRandom();

  /** Encrypts for one subscription with a fresh sender key and salt. */
  byte[] encrypt(byte[] plaintext, ECPublicKey uaPublic, byte[] auth) {
    byte[] salt = new byte[SALT_LENGTH];
    random.nextBytes(salt);
    return encrypt(plaintext, uaPublic, auth, generateSenderKeys(), salt);
  }

  /** The sender key and salt are arguments so that RFC 8291's worked example can be replayed. */
  byte[] encrypt(byte[] plaintext, ECPublicKey uaPublic, byte[] auth, KeyPair sender, byte[] salt) {
    if (plaintext.length > MAX_PLAINTEXT) {
      throw new IllegalArgumentException("push payload does not fit one record");
    }
    byte[] uaPoint = EcKeys.encode(uaPublic);
    byte[] senderPoint = EcKeys.encode((ECPublicKey) sender.getPublic());

    byte[] ecdhSecret = agree(sender, uaPublic);
    byte[] prkKey = hmac(auth, ecdhSecret);
    byte[] ikm = hmac(prkKey, concat(KEY_INFO_PREFIX, uaPoint, senderPoint, new byte[] {1}));
    byte[] prk = hmac(salt, ikm);
    byte[] cek = Arrays.copyOf(hmac(prk, concat(CEK_INFO, new byte[] {1})), 16);
    byte[] nonce = Arrays.copyOf(hmac(prk, concat(NONCE_INFO, new byte[] {1})), 12);

    byte[] ciphertext = seal(cek, nonce, concat(plaintext, new byte[] {2}));

    ByteArrayOutputStream body = new ByteArrayOutputStream(86 + ciphertext.length);
    body.writeBytes(salt);
    body.writeBytes(ByteBuffer.allocate(4).putInt(RECORD_SIZE).array());
    body.write(senderPoint.length);
    body.writeBytes(senderPoint);
    body.writeBytes(ciphertext);
    return body.toByteArray();
  }

  private static KeyPair generateSenderKeys() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
      generator.initialize(new ECGenParameterSpec("secp256r1"));
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("cannot generate a P-256 key pair", e);
    }
  }

  private static byte[] agree(KeyPair sender, ECPublicKey uaPublic) {
    try {
      KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
      agreement.init(sender.getPrivate());
      agreement.doPhase(uaPublic, true);
      return agreement.generateSecret();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("ECDH failed", e);
    }
  }

  private static byte[] hmac(byte[] key, byte[] data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return mac.doFinal(data);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 failed", e);
    }
  }

  private static byte[] seal(byte[] cek, byte[] nonce, byte[] padded) {
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE,
          new SecretKeySpec(cek, "AES"),
          new GCMParameterSpec(8 * TAG_LENGTH, nonce));
      return cipher.doFinal(padded);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("AES-GCM failed", e);
    }
  }

  private static byte[] concat(byte[]... parts) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (byte[] part : parts) {
      out.writeBytes(part);
    }
    return out.toByteArray();
  }
}
