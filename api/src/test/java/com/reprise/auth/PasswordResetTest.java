package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.reprise.apitoken.ApiTokenRevoker;
import com.reprise.auth.dto.request.ForgotPasswordRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.oauth.OAuthGrantRevoker;
import com.reprise.security.AuthProperties;
import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.Role;
import com.reprise.user.UnitSystem;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PasswordResetTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  /** Deliberately not the development default, so a hard-coded URL would fail here. */
  private static final String RESET_URL = "https://app.reprise.io/reset-password";

  @Mock private UserRepository userRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private PasswordResetTokenRepository resetTokenRepository;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private CredentialsChangeRecorder credentialsChangeRecorder;
  @Mock private ApplicationEventPublisher events;
  @Mock private ApiTokenRevoker apiTokenRevoker;
  @Mock private OAuthGrantRevoker oauthGrantRevoker;

  private PasswordResetService service;
  private User user;

  @BeforeEach
  void setUp() {
    service = serviceWith(RESET_URL);
    user = new User();
    user.setId(UuidV7.generate());
    user.setEmail("user@example.com");
    user.setPasswordHash("$2a$12$old");
    user.setDisplayName("User");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setRole(Role.USER);
    given(passwordEncoder.encode(anyString())).willReturn("$2a$12$new");
    given(resetTokenRepository.save(any(PasswordResetToken.class)))
        .willAnswer(call -> call.getArgument(0));
    // The conditional spend answers 1 by default: the offer was open when this caller reached
    // it. The test that matters most overrides this with 0 — the loser of a race.
    given(resetTokenRepository.markUsed(any(), any())).willReturn(1);
  }

  @Test
  void should_sendAnEmailWithATokenNotStoredInTheClear_when_addressIsKnown() {
    // given
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));

    // when
    service.requestReset(new ForgotPasswordRequest("user@example.com"));

    // then
    String body = bodyOfTheOnlyMessage();
    ArgumentCaptor<PasswordResetToken> saved = ArgumentCaptor.forClass(PasswordResetToken.class);
    verify(resetTokenRepository).save(saved.capture());
    assertThat(saved.getValue().getTokenHash()).isNotBlank().hasSize(64);
    assertThat(body).doesNotContain(saved.getValue().getTokenHash());
    assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
    // and: the link is the configured one and not a hard-coded default. That the value in it is
    // the value the row is a digest of has a test of its own below.
    assertThat(body).contains(RESET_URL + "?token=");
  }

  @Test
  void should_addTheTokenAsAFurtherParameter_when_theConfiguredUrlAlreadyCarriesAQuery() {
    // given: the guard on app.auth.reset-url admits any absolute http(s) URL, so a reset page
    // that carries a parameter of its own is a configuration this application accepts. Pasting
    // "?token=" onto the end of one yields "...?lang=en?token=…" — a single parameter named
    // "lang" whose value happens to end in the token, and a link that opens the page with no
    // token at all. Nothing in the flow would have reported it: the mail is sent, the row is
    // written, and the owner simply cannot get back in.
    service = serviceWith("https://app.reprise.io/reset-password?lang=en");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));

    // when
    service.requestReset(new ForgotPasswordRequest("user@example.com"));

    // then
    assertThat(bodyOfTheOnlyMessage())
        .contains("https://app.reprise.io/reset-password?lang=en&token=");
  }

  @Test
  void should_emailTheTokenTheRowIsADigestOf_when_theLinkIsBuilt() {
    // given: the two halves have to agree or the mail is a dead link, and only one of them is
    // visible to a test that stops at "a token was saved". This is also what would catch a
    // builder that percent-encodes what it appends: newRawToken is base64url (RFC 4648 §5),
    // whose whole alphabet is unreserved in RFC 3986, so a correct encoder changes nothing —
    // but one that escaped the value anyway would make the digest below disagree.
    service = serviceWith("https://app.reprise.io/reset-password");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));

    // when
    service.requestReset(new ForgotPasswordRequest("user@example.com"));

    // then
    String body = bodyOfTheOnlyMessage();
    ArgumentCaptor<PasswordResetToken> saved = ArgumentCaptor.forClass(PasswordResetToken.class);
    verify(resetTokenRepository).save(saved.capture());
    String emailed = body.substring(body.lastIndexOf("?token=") + "?token=".length());
    assertThat(emailed).matches("[A-Za-z0-9_-]+");
    assertThat(TokenHasher.sha256Hex(emailed)).isEqualTo(saved.getValue().getTokenHash());
  }

  @Test
  void should_putTheTokenAheadOfTheFragment_when_theConfiguredUrlCarriesOne() {
    // given: a reset-url with a fragment. RFC 3986 orders a URI query before its fragment, so a
    // builder puts the token there and the old concatenation did not: this emits
    // ".../?token=…#/reset-password" where "...#/reset-password?token=…" used to be.
    //
    // Nothing this repository ships is affected — both the application.yml default and the
    // documented production value are path-shaped — and there is no client here to check: this
    // is an api-only repository. What the test fixes is the obligation on whoever writes one.
    // The token is in the query; a page that read the fragment for it would find nothing.
    //
    // Pinned rather than left to be found: the behaviour changed when the link began to be
    // built, nothing failed, and the only other record of it is a sentence beside APP_RESET_URL
    // in docs/reprise-environment-config.md.
    service = serviceWith("https://app.reprise.io/#/reset-password");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));

    // when
    service.requestReset(new ForgotPasswordRequest("user@example.com"));

    // then
    String body = bodyOfTheOnlyMessage();
    assertThat(body).contains("https://app.reprise.io/?token=");
    assertThat(body).endsWith("#/reset-password");
  }

  @Test
  void should_leaveTheConfiguredUrlExactlyAsItIs_when_itAlreadyCarriesAnEscape() {
    // given: a reset page whose own parameter is percent-encoded, which is the ordinary way to
    // carry a path in a query. Re-encoding the whole URI — what UriComponentsBuilder.toUriString()
    // does, as against build().toUriString() — turns %2F into %252F and sends the owner to a
    // page that reads "/home" as literal text. The token needs no escaping to begin with, so
    // there is nothing to trade for it.
    service = serviceWith("https://app.reprise.io/reset-password?next=%2Fhome");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));

    // when
    service.requestReset(new ForgotPasswordRequest("user@example.com"));

    // then
    assertThat(bodyOfTheOnlyMessage()).contains("?next=%2Fhome&token=").doesNotContain("%252F");
  }

  @Test
  void should_doNothingVisible_when_addressIsUnknown() {
    // given
    given(userRepository.findByEmail("ghost@example.com")).willReturn(Optional.empty());

    // when: no exception — the response is identical either way, so the endpoint cannot be
    // used to discover which addresses have accounts
    service.requestReset(new ForgotPasswordRequest("ghost@example.com"));

    // then
    verify(events, never()).publishEvent(any(PasswordResetMailEvent.class));
    verify(resetTokenRepository, never()).save(any());
  }

  @Test
  void should_setTheNewPasswordAndEndEverySession_when_tokenIsValid() {
    // given
    PasswordResetToken token = storedToken("raw-token", NOW.plus(Duration.ofMinutes(10)), null);
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));

    // when
    service.reset(new ResetPasswordRequest("raw-token", "a whole new password"));

    // then: whoever knew the old password is logged out everywhere
    assertThat(user.getPasswordHash()).isEqualTo("$2a$12$new");
    // and: the offer is spent by the conditional update, which is the thing that makes it
    // single-use; the loaded copy is brought level with the row so it does not claim otherwise
    verify(resetTokenRepository).markUsed(token.getId(), NOW);
    assertThat(token.getUsedAt()).isEqualTo(NOW);
    verify(refreshTokenRepository).revokeAllForUser(user.getId(), NOW);
    InOrder order = inOrder(refreshTokenRepository, apiTokenRevoker, oauthGrantRevoker);
    order.verify(refreshTokenRepository).revokeAllForUser(user.getId(), NOW);
    order.verify(apiTokenRevoker).revokeAll(user.getId());
    order.verify(oauthGrantRevoker).revokeAll(user.getId());
  }

  @Test
  void should_stampTheCredential_when_theLinkIsRedeemed() {
    // given: recovery is what somebody does when they believe the account is taken, so an access
    // token the thief is already holding must stop working now rather than in fifteen minutes.
    // Sweeping the refresh tokens cannot reach it: nothing consults a table for a signed JWT.
    storedToken("raw-token", NOW.plus(Duration.ofMinutes(10)), null);
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));

    // when
    service.reset(new ResetPasswordRequest("raw-token", "a whole new password"));

    // then
    verify(credentialsChangeRecorder).recordChange(user, NOW);
  }

  @Test
  void should_stampNothing_when_theLinkIsRefused() {
    // given: an invented token
    given(resetTokenRepository.findByTokenHash(anyString())).willReturn(Optional.empty());

    // when / then: a refused link must not end the owner's sessions — otherwise anyone could
    // sign anyone out by guessing at reset links
    assertThatThrownBy(() -> service.reset(new ResetPasswordRequest("invented", "a new one")))
        .isInstanceOf(UnauthenticatedException.class);
    verify(credentialsChangeRecorder, never()).recordChange(any(), any());
    verify(apiTokenRevoker, never()).revokeAll(any());
    verify(oauthGrantRevoker, never()).revokeAll(any());
  }

  @Test
  void should_refuseAndChangeNothing_when_theLinkWasSpentBetweenTheReadAndTheWrite() {
    // given: the offer was open when this caller read it and gone by the time it went to spend
    // it — the losing half of two redemptions arriving together
    PasswordResetToken token = storedToken("raw-token", NOW.plus(Duration.ofMinutes(10)), null);
    given(resetTokenRepository.markUsed(token.getId(), NOW)).willReturn(0);
    // Stubbed deliberately: everything past the spend is reachable, so the assertions below
    // fail if the zero return is treated as a no-op rather than as the refusal.
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));

    // when / then: refused in the same words as an unknown link, and nothing is written —
    // above all not a second password over the one the winner just chose
    assertThatThrownBy(() -> service.reset(new ResetPasswordRequest("raw-token", "a new one")))
        .isInstanceOf(UnauthenticatedException.class);
    assertThat(user.getPasswordHash()).isEqualTo("$2a$12$old");
    verify(refreshTokenRepository, never()).revokeAllForUser(any(), any());
  }

  @Test
  void should_holdTheUserLockAcrossTheSweep_when_tokenIsValid() {
    // given
    PasswordResetToken token = storedToken("raw-token", NOW.plus(Duration.ofMinutes(10)), null);
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));

    // when
    service.reset(new ResetPasswordRequest("raw-token", "a whole new password"));

    // then: the sweep is one statement on one snapshot, so a rotation committing behind it
    // leaves a live session the password change was supposed to end. The lock is only worth
    // anything taken *before* the sweep, and the ordering is exactly the sort of detail a
    // later edit moves without noticing — see RefreshTokenRepository.lockUser.
    InOrder order = inOrder(refreshTokenRepository, resetTokenRepository);
    order.verify(refreshTokenRepository).lockUser(user.getId());
    // and: before the *first write*, which the spend now is. A reset blocked on this lock must
    // hold no row locks, or it becomes the third edge of the deadlock cycle lockUser documents.
    order.verify(resetTokenRepository).markUsed(token.getId(), NOW);
    order.verify(refreshTokenRepository).revokeAllForUser(user.getId(), NOW);
  }

  @Test
  void should_rejectReset_when_tokenWasAlreadyUsed() {
    // given
    storedToken("used-token", NOW.plus(Duration.ofMinutes(10)), NOW.minusSeconds(60));

    // when / then: single use means single use
    assertThatThrownBy(
            () -> service.reset(new ResetPasswordRequest("used-token", "another password")))
        .isInstanceOf(UnauthenticatedException.class);
    verify(refreshTokenRepository, never()).revokeAllForUser(any(), any());
  }

  @Test
  void should_rejectReset_when_tokenHasExpired() {
    // given
    storedToken("stale-token", NOW.minusSeconds(1), null);

    // when / then
    assertThatThrownBy(
            () -> service.reset(new ResetPasswordRequest("stale-token", "another password")))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectReset_when_tokenIsUnknown() {
    // given
    given(resetTokenRepository.findByTokenHash(anyString())).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(
            () -> service.reset(new ResetPasswordRequest("invented", "another password")))
        .isInstanceOf(UnauthenticatedException.class);
  }

  private PasswordResetService serviceWith(String resetUrl) {
    AuthProperties properties =
        new AuthProperties(
            null,
            Duration.ofMinutes(30),
            resetUrl,
            5,
            Duration.ofMinutes(15),
            20,
            Duration.ofMinutes(15),
            5,
            Duration.ofMinutes(15),
            Duration.ofDays(30),
            Duration.ofDays(7));
    return new PasswordResetService(
        userRepository,
        resetTokenRepository,
        refreshTokenRepository,
        passwordEncoder,
        credentialsChangeRecorder,
        events,
        properties,
        Clock.fixed(NOW, ZoneOffset.UTC),
        apiTokenRevoker,
        oauthGrantRevoker);
  }

  /** The one message the service published, which is not the same as one that has been sent. */
  private String bodyOfTheOnlyMessage() {
    ArgumentCaptor<PasswordResetMailEvent> event =
        ArgumentCaptor.forClass(PasswordResetMailEvent.class);
    verify(events).publishEvent(event.capture());
    assertThat(event.getValue().to()).isEqualTo("user@example.com");
    return event.getValue().body();
  }

  private PasswordResetToken storedToken(String raw, Instant expiresAt, Instant usedAt) {
    PasswordResetToken token = new PasswordResetToken();
    token.setId(UuidV7.generate());
    token.setUserId(user.getId());
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setExpiresAt(expiresAt);
    token.setUsedAt(usedAt);
    given(resetTokenRepository.findByTokenHash(TokenHasher.sha256Hex(raw)))
        .willReturn(Optional.of(token));
    return token;
  }
}
