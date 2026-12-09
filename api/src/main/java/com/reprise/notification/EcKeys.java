package com.reprise.notification;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/**
 * The P-256 keys of Web Push in their raw wire forms: a 65-byte uncompressed point and a 32-byte
 * scalar. The JDK reads neither directly, so both VAPID and the encryption go through here.
 */
final class EcKeys {

  static final int POINT_LENGTH = 65;
  static final int SCALAR_LENGTH = 32;
  private static final int COORDINATE_LENGTH = 32;

  private static final ECParameterSpec P256 = p256();

  private EcKeys() {}

  static ECPublicKey publicKey(byte[] point) {
    if (point == null || point.length != POINT_LENGTH || point[0] != 0x04) {
      throw new IllegalArgumentException("not an uncompressed P-256 point");
    }
    ECPoint w =
        new ECPoint(
            new BigInteger(1, Arrays.copyOfRange(point, 1, 1 + COORDINATE_LENGTH)),
            new BigInteger(1, Arrays.copyOfRange(point, 1 + COORDINATE_LENGTH, POINT_LENGTH)));
    requireOnCurve(w);
    try {
      return (ECPublicKey)
          KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(w, P256));
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("not a valid P-256 point", e);
    }
  }

  /**
   * The JDK builds a key from any pair of numbers and fails only later, at the first key agreement,
   * so a point that is not on the curve would be stored and then fail every send. Checks both
   * coordinates are field elements and that y² = x³ + ax + b (mod p).
   */
  private static void requireOnCurve(ECPoint w) {
    BigInteger p = ((ECFieldFp) P256.getCurve().getField()).getP();
    BigInteger x = w.getAffineX();
    BigInteger y = w.getAffineY();
    boolean inField = x.compareTo(p) < 0 && y.compareTo(p) < 0;
    BigInteger left = y.multiply(y).mod(p);
    BigInteger right =
        x.multiply(x)
            .multiply(x)
            .add(P256.getCurve().getA().multiply(x))
            .add(P256.getCurve().getB())
            .mod(p);
    if (!inField || !left.equals(right)) {
      throw new IllegalArgumentException("not a point on the P-256 curve");
    }
  }

  static ECPrivateKey privateKey(byte[] scalar) {
    if (scalar == null || scalar.length != SCALAR_LENGTH) {
      throw new IllegalArgumentException("not a 32-byte P-256 scalar");
    }
    try {
      return (ECPrivateKey)
          KeyFactory.getInstance("EC")
              .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), P256));
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("not a valid P-256 scalar", e);
    }
  }

  static byte[] encode(ECPublicKey key) {
    byte[] point = new byte[POINT_LENGTH];
    point[0] = 0x04;
    copyUnsigned(key.getW().getAffineX(), point, 1);
    copyUnsigned(key.getW().getAffineY(), point, 1 + COORDINATE_LENGTH);
    return point;
  }

  /** Writes {@code value} right-aligned into a 32-byte slot, dropping BigInteger's sign byte. */
  private static void copyUnsigned(BigInteger value, byte[] target, int offset) {
    byte[] raw = value.toByteArray();
    int length = Math.min(raw.length, COORDINATE_LENGTH);
    System.arraycopy(raw, raw.length - length, target, offset + COORDINATE_LENGTH - length, length);
  }

  private static ECParameterSpec p256() {
    try {
      AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
      parameters.init(new ECGenParameterSpec("secp256r1"));
      return parameters.getParameterSpec(ECParameterSpec.class);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("the JDK has no P-256 curve", e);
    }
  }
}
