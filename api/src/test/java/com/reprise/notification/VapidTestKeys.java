package com.reprise.notification;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;

/** A freshly generated P-256 pair, encoded the way the configuration carries it. */
final class VapidTestKeys {

  static final String SUBJECT = "https://reprise.example";

  private VapidTestKeys() {}

  static KeyPair generate() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(new ECGenParameterSpec("secp256r1"));
    return generator.generateKeyPair();
  }

  static String privateScalar(KeyPair pair) {
    byte[] raw = ((ECPrivateKey) pair.getPrivate()).getS().toByteArray();
    byte[] scalar = new byte[32];
    int copy = Math.min(raw.length, 32);
    System.arraycopy(raw, raw.length - copy, scalar, 32 - copy, copy);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(scalar);
  }

  static String publicPoint(KeyPair pair) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(EcKeys.encode((ECPublicKey) pair.getPublic()));
  }

  static VapidProperties properties(KeyPair pair) {
    return new VapidProperties(publicPoint(pair), privateScalar(pair), SUBJECT);
  }

  static byte[] decode(String base64Url) {
    return Base64.getUrlDecoder().decode(base64Url);
  }

  static byte[] slice(byte[] source, int from, int to) {
    return Arrays.copyOfRange(source, from, to);
  }
}
