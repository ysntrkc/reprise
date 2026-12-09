package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;

import org.junit.jupiter.api.Test;

class EcKeysTest {

  // The P-256 field prime
  private static final BigInteger P =
      new BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);

  private static byte[] point(BigInteger x, BigInteger y) {
    byte[] point = new byte[EcKeys.POINT_LENGTH];
    point[0] = 0x04;
    copy(x, point, 1);
    copy(y, point, 33);
    return point;
  }

  private static void copy(BigInteger value, byte[] target, int offset) {
    byte[] raw = value.toByteArray();
    int length = Math.min(raw.length, 32);
    System.arraycopy(raw, raw.length - length, target, offset + 32 - length, length);
  }

  @Test
  void should_acceptAPointOnTheCurve_when_itWasGeneratedByTheJdk() throws Exception {
    // given
    KeyPair pair = VapidTestKeys.generate();
    byte[] encoded = EcKeys.encode((ECPublicKey) pair.getPublic());

    // when / then
    assertThat(EcKeys.publicKey(encoded)).isEqualTo(pair.getPublic());
  }

  @Test
  void should_refuseAPoint_when_itIsNotOnTheCurve() {
    // given: (1, 2) has the right length and prefix but satisfies no P-256 equation
    byte[] offCurve = point(BigInteger.ONE, BigInteger.TWO);

    // when / then
    assertThatThrownBy(() -> EcKeys.publicKey(offCurve))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void should_refuseAPoint_when_aCoordinateIsNotBelowThePrime() {
    // given: x equal to p is the residue 0, but it is not a field element
    byte[] unreduced = point(P, BigInteger.ONE);

    // when / then
    assertThatThrownBy(() -> EcKeys.publicKey(unreduced))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
