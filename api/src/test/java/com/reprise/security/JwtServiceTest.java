package com.reprise.security;

import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.CredentialsChangedAtReader;
import com.reprise.user.Role;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.MacAlgorithm;

class JwtServiceTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");
  private static final String SECRET =
      Base64.getEncoder()
          .encodeToString("a".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  private static final UUID USER_ID = UuidV7.generate();

  /**
   * When this account's credential was set, as the row holds it. Deliberately carries sub-second
   * digits: they are what a comparison of whole seconds would round away.
   */
  private static final Instant CREDENTIALS_SET = Instant.parse("2026-08-01T12:00:00.123456Z");

  /** The account exists and its credential has not moved since {@link #CREDENTIALS_SET}. */
  private static final CredentialsChangedAtReader UNCHANGED =
      userId -> Optional.of(CREDENTIALS_SET);

  private static long micros(Instant instant) {
    return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
  }

  private JwtService serviceAt(Instant instant) {
    return serviceAt(instant, UNCHANGED);
  }

  private JwtService serviceAt(Instant instant, CredentialsChangedAtReader credentials) {
    JwtProperties properties =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", SECRET);
    return new JwtService(properties, Clock.fixed(instant, ZoneOffset.UTC), credentials);
  }

  /**
   * A token minted with this deployment's own signing key and issuer — authentic by every check
   * except the one under test. Claims are added by the caller, so a test can leave one out. The
   * expiry is set through {@code claim("exp", seconds)} rather than {@code expiration(Date)}: jjwt
   * converts a numeric {@code exp} itself, which keeps {@code java.util.Date} out of the test
   * sources where it stays banned. Without it every token here would be rejected for having no
   * expiry, and each of these tests would pass without ever reaching the check it names.
   */
  private JwtBuilder tokenFromUs() {
    return Jwts.builder()
        .issuer("https://api.reprise.io")
        .claim("email", "user@example.com")
        .claim("credentialsChangedAt", micros(CREDENTIALS_SET))
        .claim("exp", NOW.plus(Duration.ofMinutes(15)).getEpochSecond());
  }

  private String signedByUs(JwtBuilder builder, MacAlgorithm algorithm) {
    SecretKey ourKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET));
    return builder.signWith(ourKey, algorithm).compact();
  }

  @Test
  void should_returnTheOriginalClaims_when_tokenIsIssuedThenParsed() {
    // given
    JwtService service = serviceAt(NOW);
    String token =
        service.issueAccessToken(USER_ID, "user@example.com", Role.ADMIN, CREDENTIALS_SET);

    // when
    CurrentUser parsed = service.parse(token);

    // then
    assertThat(parsed.userId()).isEqualTo(USER_ID);
    assertThat(parsed.email()).isEqualTo("user@example.com");
    assertThat(parsed.role()).isEqualTo(Role.ADMIN);
  }

  @Test
  void should_acceptToken_when_theTestEnvelopeCarriesEveryClaim() {
    // given: the control for every hand-minted token below. They all assert a rejection, so a
    // helper that quietly produced an unacceptable envelope — a dropped exp, a misspelt issuer —
    // would leave each of them passing without ever reaching the check it names.
    String complete =
        signedByUs(
            tokenFromUs().subject(USER_ID.toString()).claim("role", Role.USER.name()),
            Jwts.SIG.HS512);

    // when / then
    assertThat(serviceAt(NOW).parse(complete).userId()).isEqualTo(USER_ID);
  }

  @Test
  void should_rejectToken_when_itHasExpired() {
    // given: issued at NOW with a 15 minute life, read 16 minutes later
    String token =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    JwtService later = serviceAt(NOW.plus(Duration.ofMinutes(16)));

    // when / then: time is frozen, not slept
    assertThatThrownBy(() -> later.parse(token)).isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_acceptToken_when_readOneSecondBeforeExpiry() {
    // given: the boundary itself must still work
    String token =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    JwtService later = serviceAt(NOW.plus(Duration.ofMinutes(14)).plusSeconds(59));

    // when / then
    assertThat(later.parse(token).userId()).isEqualTo(USER_ID);
  }

  @Test
  void should_rejectToken_when_signatureIsTampered() {
    // given: flip the first character of the signature, not the last. An HS512 signature is 64
    // bytes carried in 86 base64url characters, so the final character encodes only the low two
    // bits of the last byte: 'A' and 'B' differ solely in padding bits the decoder discards, and
    // decode("...A") equals decode("...B"). Tampering with the last character is therefore a
    // no-op for every signature that already ends in 'A' — one of its four possible values,
    // measured at 737 of 3000 tokens (24.6%) — which would red this build at random. The first
    // character has all six bits significant.
    String token =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    int signatureStart = token.lastIndexOf('.') + 1;
    char first = token.charAt(signatureStart);
    String tampered =
        token.substring(0, signatureStart)
            + (first == 'A' ? 'B' : 'A')
            + token.substring(signatureStart + 1);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(tampered))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_signedWithAnotherSecret() {
    // given: a well-formed token from a different deployment
    String foreignSecret =
        Base64.getEncoder()
            .encodeToString("b".repeat(64).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    JwtProperties foreign =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", foreignSecret);
    String token =
        new JwtService(foreign, Clock.fixed(NOW, ZoneOffset.UTC), UNCHANGED)
            .issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(token))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_issuerIsNotOurs() {
    // given
    JwtProperties otherIssuer =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://evil.example", SECRET);
    String token =
        new JwtService(otherIssuer, Clock.fixed(NOW, ZoneOffset.UTC), UNCHANGED)
            .issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(token))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_itIsUnsignedUnderAlgNone() {
    // given: the classic downgrade. Take a genuine payload and re-present it under a header
    // claiming alg:none with an empty signature. A parser that reads claims before it checks the
    // signature hands out whatever role the attacker typed, and the tampering and foreign-secret
    // tests above would not notice: this token carries no signature to tamper with.
    String token =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    String payload = token.split("\\.")[1];
    String noneHeader =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString("{\"alg\":\"none\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(noneHeader + "." + payload + "."))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_itIsSignedWithHs256UnderTheSameSecret() {
    // given: a token this deployment's own key verifies, minted under the weaker algorithm.
    // verifyWith() supplies a key, not an algorithm constraint — jjwt reads alg from the header
    // and verifies with whichever HMAC variant it names, and our 512-bit key clears HS256's
    // 256-bit floor. Pinning the algorithm is what stops key reuse becoming a downgrade.
    String hs256 =
        signedByUs(
            tokenFromUs().subject(USER_ID.toString()).claim("role", Role.ADMIN.name()),
            Jwts.SIG.HS256);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(hs256))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_itsPayloadIsCompressed() {
    // given: authentic in every other respect, so only the zip header can be what refuses it.
    // jjwt inflates such a payload with no size limit (CVE-2026-142242), and nothing here ever
    // issues one.
    String compressed =
        signedByUs(
            tokenFromUs()
                .subject(USER_ID.toString())
                .claim("role", Role.ADMIN.name())
                .compressWith(Jwts.ZIP.DEF),
            Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(compressed))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theRoleClaimIsMissing() {
    // given: correctly signed and correctly issued, but carrying no role — the shape any other
    // token signed with this key arrives in, such as a refresh token presented as a Bearer token.
    // Claims.get answers null instead of throwing, so an unguarded Role.valueOf(null) makes this
    // a 500 at the filter rather than a 401.
    String noRole = signedByUs(tokenFromUs().subject(USER_ID.toString()), Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(noRole))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theSubjectIsMissing() {
    // given: same again for the id — UUID.fromString(null) throws NullPointerException, which is
    // neither JwtException nor IllegalArgumentException and so escapes the catch entirely
    String noSubject = signedByUs(tokenFromUs().claim("role", Role.USER.name()), Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(noSubject))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theEmailClaimIsMissing() {
    // given: the principal Task 5 hands to controllers must never carry a null field
    String noEmail =
        signedByUs(
            Jwts.builder()
                .issuer("https://api.reprise.io")
                .subject(USER_ID.toString())
                .claim("role", Role.USER.name())
                .claim("exp", NOW.plus(Duration.ofMinutes(15)).getEpochSecond()),
            Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(noEmail))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_itCarriesNoExpiryClaim() {
    // given: our key, our issuer, and every claim a principal needs — but no exp at all. jjwt
    // only enforces expiry when the claim is present, so a token minted without one is valid
    // forever. Nothing issueAccessToken produces looks like this; anything else ever signed
    // with this key might, and an access token that never expires cannot be revoked by waiting.
    String everlasting =
        signedByUs(
            Jwts.builder()
                .issuer("https://api.reprise.io")
                .subject(USER_ID.toString())
                .claim("email", "user@example.com")
                .claim("role", Role.USER.name()),
            Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(everlasting))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theCredentialChangedAfterItWasMinted() {
    // given: a session someone was holding when the account's password was replaced. The refresh
    // token behind it is already swept, so no *new* access token can be minted — but this one was
    // minted minutes ago and nothing consulted a table for it, so it kept working for the rest of
    // its fifteen minutes. That is the whole of the gap this claim closes.
    String minted =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    JwtService afterTheChange =
        serviceAt(NOW, userId -> Optional.of(CREDENTIALS_SET.plusSeconds(60)));

    // when / then
    assertThatThrownBy(() -> afterTheChange.parse(minted))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_acceptToken_when_itWasMintedAfterTheCredentialChange() {
    // given: the other half, and the half a check that simply refused everything would pass
    // without. Logging in again has to work immediately, in the same second — the pair a reset
    // hands back is minted from the row the reset has just stamped.
    Instant changed = CREDENTIALS_SET.plusSeconds(60);
    String fresh = serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, changed);

    // when / then
    assertThat(serviceAt(NOW, userId -> Optional.of(changed)).parse(fresh).userId())
        .isEqualTo(USER_ID);
  }

  @Test
  void should_rejectToken_when_theChangeLandedInTheSameSecondItWasMinted() {
    // given: the account's credential was set 123456 microseconds into a second, and the token
    // was minted at the top of that same second. Both a comparison of the token's `iat` against
    // the column and any comparison rounded to whole seconds would call these equal and admit a
    // token from before the change. The claim carries microseconds and is compared for equality,
    // so the resolution of the check is the resolution of the column.
    String minted =
        serviceAt(NOW)
            .issueAccessToken(
                USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET.truncatedTo(SECONDS));

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(minted))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_itCarriesNoCredentialClaim() {
    // given: our key, our issuer and every other claim, but nothing to compare the row against —
    // the shape every access token this deployment had already issued arrives in. An absent claim
    // is refused rather than waved through, so the check has no "we cannot tell" branch to hide
    // in and a mint that stopped stamping the claim fails loudly at the next request.
    String unstamped =
        signedByUs(
            Jwts.builder()
                .issuer("https://api.reprise.io")
                .subject(USER_ID.toString())
                .claim("email", "user@example.com")
                .claim("role", Role.USER.name())
                .claim("exp", NOW.plus(Duration.ofMinutes(15)).getEpochSecond()),
            Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(unstamped))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theCredentialClaimIsNotANumber() {
    // given: the claim is read as a Long, and jjwt throws RequiredTypeException — a JwtException,
    // so it lands in the catch below as a 401. Left unchecked it would escape the filter as a 500
    // instead, which is the shape every other malformed-token test here exists to prevent.
    String misTyped =
        signedByUs(
            Jwts.builder()
                .issuer("https://api.reprise.io")
                .subject(USER_ID.toString())
                .claim("email", "user@example.com")
                .claim("role", Role.USER.name())
                .claim("credentialsChangedAt", "not a number")
                .claim("exp", NOW.plus(Duration.ofMinutes(15)).getEpochSecond()),
            Jwts.SIG.HS512);

    // when / then
    assertThatThrownBy(() -> serviceAt(NOW).parse(misTyped))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectToken_when_theAccountNoLongerExists() {
    // given: a token minted for an account that has since been purged. There is no stamp to
    // match, and "no row" is not "unchanged" — the same reading AuthService.login takes of a
    // credential re-read that comes back empty.
    String minted =
        serviceAt(NOW).issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);
    JwtService afterThePurge = serviceAt(NOW, userId -> Optional.empty());

    // when / then
    assertThatThrownBy(() -> afterThePurge.parse(minted))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_readTheStampOnlyForTheTokenSubject_when_aTokenIsParsed() {
    // given: the lookup is keyed on the subject of the token being parsed. Keyed on anything
    // else — a request attribute, a thread local — one caller's token would be checked against
    // another caller's row, and under load the check would pass for the wrong reason.
    AtomicReference<UUID> asked = new AtomicReference<>();
    JwtService service =
        serviceAt(
            NOW,
            userId -> {
              asked.set(userId);
              return Optional.of(CREDENTIALS_SET);
            });
    String minted =
        service.issueAccessToken(USER_ID, "user@example.com", Role.USER, CREDENTIALS_SET);

    // when
    service.parse(minted);

    // then
    assertThat(asked.get()).isEqualTo(USER_ID);
  }

  @Test
  void should_rejectToken_when_valueIsNotAJwtAtAll() {
    // given / when / then: a garbage Authorization header is a 401, never a 500
    assertThatThrownBy(() -> serviceAt(NOW).parse("not.a.jwt"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_refuseTheSecret_when_itIsTooShortForHs512() {
    // given: 32 bytes — enough key material for HS256, half of what HS512 requires. jjwt's
    // Keys.hmacShaKeyFor accepts material this short and silently sizes the key to it, so
    // without an explicit check the deployment starts and fails at the first signature.
    String shortSecret =
        Base64.getEncoder()
            .encodeToString("a".repeat(32).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    JwtProperties weak =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", shortSecret);
    Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);

    // when / then: the failure belongs to startup, not to the first login
    assertThatThrownBy(() -> new JwtService(weak, frozen, UNCHANGED))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("512");
  }

  @Test
  void should_nameTheProperty_when_theSecretIsNotBase64() {
    // given: exactly what production binds when JWT_SECRET is unset. Spring's binder resolves
    // placeholders leniently, so the unresolved "${JWT_SECRET}" arrives as the literal value and
    // satisfies @NotBlank; the raw jjwt failure is "Illegal base64 character: '_'", which names
    // neither the property nor the environment variable an operator has to go and set.
    JwtProperties unresolved =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", "${JWT_SECRET}");
    Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);

    // when / then
    assertThatThrownBy(() -> new JwtService(unresolved, frozen, UNCHANGED))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("app.jwt.secret")
        .hasMessageContaining("JWT_SECRET");
  }

  @Test
  void should_reportTheConfiguredAccessTtl_when_asked() {
    // given / when / then: the login response quotes this lifetime, so it has to be the same
    // value the token was actually stamped with
    assertThat(serviceAt(NOW).accessTtl()).isEqualTo(Duration.ofMinutes(15));
  }
}
