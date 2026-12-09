package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;

import org.junit.jupiter.api.Test;

class VapidKeysTest {

  @Test
  void should_beDisabled_when_bothKeysAreBlank() {
    // given / when
    VapidKeys blank = new VapidKeys(new VapidProperties("", "", ""));
    VapidKeys unset = new VapidKeys(new VapidProperties(null, null, null));

    // then
    assertThat(blank.enabled()).isFalse();
    assertThat(unset.enabled()).isFalse();
  }

  @Test
  void should_loadThePair_when_itMatches() throws Exception {
    // given
    KeyPair pair = VapidTestKeys.generate();
    VapidProperties properties = VapidTestKeys.properties(pair);

    // when
    VapidKeys keys = new VapidKeys(properties);

    // then
    assertThat(keys.enabled()).isTrue();
    assertThat(keys.publicKeyBase64Url()).isEqualTo(properties.publicKey());
    assertThat(keys.publicKey()).isEqualTo(pair.getPublic());
    assertThat(keys.privateKey()).isEqualTo(pair.getPrivate());
  }

  @Test
  void should_publishThePointWithoutPadding_when_theOperatorPastedItPadded() throws Exception {
    // given: a 65-byte point encodes to 88 base64url characters with one trailing '='
    KeyPair pair = VapidTestKeys.generate();
    String unpadded = VapidTestKeys.publicPoint(pair);
    String padded = unpadded + "=";

    // when
    VapidKeys keys =
        new VapidKeys(
            new VapidProperties(padded, VapidTestKeys.privateScalar(pair), VapidTestKeys.SUBJECT));

    // then: the form browsers and the VAPID header expect
    assertThat(keys.publicKeyBase64Url()).isEqualTo(unpadded);
  }

  @Test
  void should_failAtStartup_when_thePairIsMismatched() throws Exception {
    // given: one pair's public point beside another pair's scalar
    KeyPair first = VapidTestKeys.generate();
    KeyPair second = VapidTestKeys.generate();
    VapidProperties mismatched =
        new VapidProperties(
            VapidTestKeys.publicPoint(first),
            VapidTestKeys.privateScalar(second),
            VapidTestKeys.SUBJECT);

    // when / then: the message never quotes key material
    assertThatThrownBy(() -> new VapidKeys(mismatched))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(VapidTestKeys.privateScalar(second))
        .hasMessageNotContaining(VapidTestKeys.publicPoint(first));
  }

  @Test
  void should_failAtStartup_when_onlyOneKeyIsSet() throws Exception {
    // given
    KeyPair pair = VapidTestKeys.generate();

    // when / then
    assertThatThrownBy(
            () ->
                new VapidKeys(
                    new VapidProperties(
                        VapidTestKeys.publicPoint(pair), "", VapidTestKeys.SUBJECT)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                new VapidKeys(
                    new VapidProperties(
                        "", VapidTestKeys.privateScalar(pair), VapidTestKeys.SUBJECT)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void should_failAtStartup_when_aKeyIsMalformed() throws Exception {
    // given
    KeyPair pair = VapidTestKeys.generate();

    // when / then: not base64url, a scalar of the wrong length, a point that is too short
    assertThatThrownBy(
            () ->
                new VapidKeys(
                    new VapidProperties(
                        VapidTestKeys.publicPoint(pair), "!!not base64!!", VapidTestKeys.SUBJECT)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                new VapidKeys(
                    new VapidProperties(
                        VapidTestKeys.publicPoint(pair), "AAAA", VapidTestKeys.SUBJECT)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                new VapidKeys(
                    new VapidProperties(
                        "AAAA", VapidTestKeys.privateScalar(pair), VapidTestKeys.SUBJECT)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void should_failAtStartup_when_keysAreSetWithoutASubject() throws Exception {
    // given: push services ask who is sending, so a pair with no subject is a misconfiguration
    KeyPair pair = VapidTestKeys.generate();
    VapidProperties noSubject =
        new VapidProperties(
            VapidTestKeys.publicPoint(pair), VapidTestKeys.privateScalar(pair), " ");

    // when / then
    assertThatThrownBy(() -> new VapidKeys(noSubject)).isInstanceOf(IllegalStateException.class);
  }
}
