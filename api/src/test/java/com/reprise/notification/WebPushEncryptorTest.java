package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;

import org.junit.jupiter.api.Test;

/**
 * RFC 8291 Appendix A pins every byte of the encryption; the public overload is checked for its
 * shape, since its key and salt are random.
 */
class WebPushEncryptorTest {

  private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
  private static final String UA_PUBLIC =
      "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
  private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
  private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
  private static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24";
  private static final String EXPECTED =
      "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

  private final WebPushEncryptor encryptor = new WebPushEncryptor();

  @Test
  void should_matchRfc8291AppendixA_when_senderKeyAndSaltAreFixed() {
    // given: the Appendix A inputs; the sender's public point is read from the expected body
    byte[] expected = VapidTestKeys.decode(EXPECTED);
    byte[] senderPoint = VapidTestKeys.slice(expected, 21, 86);
    KeyPair sender =
        new KeyPair(
            EcKeys.publicKey(senderPoint), EcKeys.privateKey(VapidTestKeys.decode(AS_PRIVATE)));
    ECPublicKey uaPublic = EcKeys.publicKey(VapidTestKeys.decode(UA_PUBLIC));

    // when
    byte[] body =
        encryptor.encrypt(
            VapidTestKeys.decode(PLAINTEXT),
            uaPublic,
            VapidTestKeys.decode(AUTH),
            sender,
            VapidTestKeys.decode(SALT));

    // then
    assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(body)).isEqualTo(EXPECTED);
  }

  @Test
  void should_writeHeaderAndSizedCiphertext_when_senderKeyAndSaltAreRandom() throws Exception {
    // given
    ECPublicKey uaPublic = (ECPublicKey) VapidTestKeys.generate().getPublic();
    byte[] auth = new byte[16];
    byte[] plaintext = "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    // when
    byte[] first = encryptor.encrypt(plaintext, uaPublic, auth);
    byte[] second = encryptor.encrypt(plaintext, uaPublic, auth);

    // then: salt(16) || 4096 || 65 || sender point(65) || plaintext + delimiter + 16-byte tag
    assertThat(first).hasSize(16 + 4 + 1 + 65 + plaintext.length + 1 + 16);
    assertThat(ByteBuffer.wrap(first).getInt(16)).isEqualTo(4096);
    assertThat(first[20]).isEqualTo((byte) 65);
    assertThat(first[21]).isEqualTo((byte) 0x04);
    assertThat(VapidTestKeys.slice(first, 0, 16)).isNotEqualTo(VapidTestKeys.slice(second, 0, 16));
  }

  @Test
  void should_refuseThePayload_when_itCannotFitOneRecord() throws Exception {
    // given: one byte past 4096 - 16 (tag) - 1 (delimiter)
    ECPublicKey uaPublic = (ECPublicKey) VapidTestKeys.generate().getPublic();

    // when / then
    assertThatThrownBy(() -> encryptor.encrypt(new byte[4080], uaPublic, new byte[16]))
        .isInstanceOf(IllegalArgumentException.class);
    // and the largest payload that does fit fills the record exactly: 86-byte header + 4096
    assertThat(encryptor.encrypt(new byte[4079], uaPublic, new byte[16])).hasSize(86 + 4096);
  }
}
