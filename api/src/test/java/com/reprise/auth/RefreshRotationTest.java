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
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.Role;
import com.reprise.user.TestUsers;
import com.reprise.user.UnitSystem;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RefreshRotationTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");
  private static final UUID FAMILY = UUID.randomUUID();

  /** When this account's credential was set — before any of these rotations. */
  private static final Instant STAMPED_AT = Instant.parse("2026-07-01T08:00:00.111222Z");

  @Mock private UserRepository userRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private TokenPairIssuer tokenPairIssuer;

  private RefreshRotationService service;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new RefreshRotationService(
            userRepository,
            refreshTokenRepository,
            tokenPairIssuer,
            Clock.fixed(NOW, ZoneOffset.UTC));
    user = new User();
    user.setId(UuidV7.generate());
    user.setEmail("user@example.com");
    user.setPasswordHash("$2a$12$stored");
    TestUsers.stampCredentials(user, STAMPED_AT);
    user.setDisplayName("User");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setRole(Role.USER);
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));
    given(tokenPairIssuer.issue(any(), any(), any()))
        .willReturn(new TokenPairResponse("access-token", "refresh-token", 900, null));
    // Spending the presented generation is a conditional update, and a rotation that cannot
    // spend it has lost a race for it. Mockito's default of 0 would send every test here down
    // the reuse branch, so the ordinary answer is stated once and overridden where it matters.
    given(refreshTokenRepository.revokeGeneration(any(), any())).willReturn(1);
  }

  private RefreshToken storedToken(String raw, Instant expiresAt, Instant revokedAt) {
    RefreshToken token = new RefreshToken();
    token.setId(UuidV7.generate());
    token.setUserId(user.getId());
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setFamilyId(FAMILY);
    token.setExpiresAt(expiresAt);
    token.setRevokedAt(revokedAt);
    given(refreshTokenRepository.findByTokenHash(TokenHasher.sha256Hex(raw)))
        .willReturn(Optional.of(token));
    return token;
  }

  @Test
  void should_issueANewPairInTheSameFamily_when_tokenIsValid() {
    // given
    storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    var response = service.refresh(new RefreshRequest("current"), "junit");

    // then: the same chain, not a new one — a rotation that started a family would leave the
    // old one unfalsifiable, because reuse is only detectable within a chain
    verify(tokenPairIssuer).issue(user, FAMILY, "junit");
    assertThat(response.refreshToken()).isNotBlank().isNotEqualTo("current");
  }

  @Test
  void should_mintFromTheRowItLoadedUnderTheLock_when_rotationSucceeds() {
    // given: the account is read after both locks are taken, so the stamp on the instance handed
    // to the issuer is the committed one. A rotation that minted from a stale copy would hand
    // back an access token refused on its first use.
    storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    service.refresh(new RefreshRequest("current"), "junit");

    // then
    ArgumentCaptor<User> minted = ArgumentCaptor.forClass(User.class);
    verify(tokenPairIssuer).issue(minted.capture(), any(UUID.class), anyString());
    assertThat(minted.getValue().getCredentialsChangedAt()).isEqualTo(STAMPED_AT);
  }

  @Test
  void should_revokeTheUsedGeneration_when_rotationSucceeds() {
    // given
    RefreshToken current = storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    service.refresh(new RefreshRequest("current"), "junit");

    // then: a rotated token must never work twice
    assertThat(current.getRevokedAt()).isEqualTo(NOW);
  }

  @Test
  void should_takeTheFamilyLockBeforeDecidingAnything_when_refreshing() {
    // given
    RefreshToken current = storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    service.refresh(new RefreshRequest("current"), "junit");

    // then: the lock is what lets a sweep see a rotation running beside it and a spend see a
    // sweep. Taken after either of them it serialises nothing, and the ordering is exactly the
    // sort of detail a later edit moves without noticing.
    InOrder order = inOrder(refreshTokenRepository, tokenPairIssuer);
    order.verify(refreshTokenRepository).lockFamily(FAMILY);
    order.verify(refreshTokenRepository).revokeGeneration(current.getId(), NOW);
    order.verify(tokenPairIssuer).issue(user, FAMILY, "junit");
  }

  @Test
  void should_takeTheUserLockBeforeTheFamilyLock_when_refreshing() {
    // given
    storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    service.refresh(new RefreshRequest("current"), "junit");

    // then: a password reset sweeps every family this user has at once, so it cannot take the
    // family lock — it takes the user lock instead, and a rotation that does not hold that lock
    // lands its successor behind the sweep's snapshot and survives the password change.
    // Ordered user-then-family here and everywhere, so no two callers can hold one and wait for
    // the other.
    InOrder order = inOrder(refreshTokenRepository, tokenPairIssuer);
    order.verify(refreshTokenRepository).lockUser(user.getId());
    order.verify(refreshTokenRepository).lockFamily(FAMILY);
    order.verify(tokenPairIssuer).issue(user, FAMILY, "junit");
  }

  @Test
  void should_revokeTheWholeFamily_when_aRotatedTokenIsPresentedAgain() {
    // given: this generation was already rotated away
    storedToken("stolen", NOW.plus(Duration.ofDays(10)), NOW.minus(Duration.ofMinutes(5)));

    // when / then: re-presentation means two parties hold the chain — end all of it
    assertThatThrownBy(() -> service.refresh(new RefreshRequest("stolen"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(refreshTokenRepository).revokeFamily(FAMILY, NOW);
  }

  @Test
  void should_revokeTheWholeFamily_when_anotherCallerSpentTheGenerationFirst() {
    // given: the token was live when this call read it, and gone by the time it went to spend it
    storedToken("contended", NOW.plus(Duration.ofDays(10)), null);
    given(refreshTokenRepository.revokeGeneration(any(), any())).willReturn(0);

    // when / then: two parties presented one token, and which of them owns it is exactly what
    // cannot be known — so no successor is issued to either and the chain ends
    assertThatThrownBy(() -> service.refresh(new RefreshRequest("contended"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(refreshTokenRepository).revokeFamily(FAMILY, NOW);
    verify(refreshTokenRepository, never()).save(any());
  }

  @Test
  void should_refuseInTheSameWords_when_theTokenIsUnknownExpiredReplayedOrContended() {
    // given: all four ways a refresh is turned away, including losing the race to spend a
    // generation that was live when this call read it
    storedToken("stale", NOW.minusSeconds(1), null);
    storedToken("replayed", NOW.plus(Duration.ofDays(10)), NOW.minus(Duration.ofMinutes(5)));
    storedToken("contended", NOW.plus(Duration.ofDays(10)), null);
    given(refreshTokenRepository.revokeGeneration(any(), any())).willReturn(0);
    given(refreshTokenRepository.findByTokenHash(TokenHasher.sha256Hex("invented")))
        .willReturn(Optional.empty());

    // when
    String unknown = refusalOf("invented");
    String expired = refusalOf("stale");
    String replayed = refusalOf("replayed");
    String contended = refusalOf("contended");

    // then: the server treats a replay very differently from an unknown value — it ends the
    // family — and the client must not be able to tell, or whoever stole a token learns from
    // the wording that their copy was a real one
    assertThat(unknown).isEqualTo(expired).isEqualTo(replayed).isEqualTo(contended);
  }

  private String refusalOf(String rawToken) {
    try {
      service.refresh(new RefreshRequest(rawToken), "junit");
      throw new AssertionError("expected " + rawToken + " to be refused");
    } catch (UnauthenticatedException e) {
      return e.getMessage();
    }
  }

  @Test
  void should_rejectRefresh_when_tokenHasExpired() {
    // given
    storedToken("stale", NOW.minusSeconds(1), null);

    // when / then
    assertThatThrownBy(() -> service.refresh(new RefreshRequest("stale"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(refreshTokenRepository, never()).save(any());
  }

  @Test
  void should_rejectRefresh_when_expiryIsNow() {
    // given: the instant of expiry itself is already spent, not the last usable moment
    storedToken("edge", NOW, null);

    // when / then
    assertThatThrownBy(() -> service.refresh(new RefreshRequest("edge"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(refreshTokenRepository, never()).save(any());
  }

  @Test
  void should_rejectRefresh_when_tokenIsUnknown() {
    // given
    given(refreshTokenRepository.findByTokenHash(anyString())).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.refresh(new RefreshRequest("invented"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_revokeTheFamily_when_userLogsOut() {
    // given
    storedToken("current", NOW.plus(Duration.ofDays(10)), null);

    // when
    service.logout(user.getId(), new RefreshRequest("current"));

    // then: logging out ends the session on that device, not merely this generation — and the
    // sweep runs under the same lock a rotation takes, or a refresh already in flight lands its
    // successor behind it and the device stays logged in for the token's full thirty days
    InOrder order = inOrder(refreshTokenRepository);
    order.verify(refreshTokenRepository).lockFamily(FAMILY);
    order.verify(refreshTokenRepository).revokeFamily(FAMILY, NOW);
  }

  @Test
  void should_notRevokeAnything_when_theTokenPresentedToLogoutBelongsToAnotherUser() {
    // given: /auth/logout is the one auth endpoint documented "Auth: JWT", so the caller is
    // known — and the body is not. A digest that resolves to somebody else's chain is a
    // request to end a session this caller does not hold.
    storedToken("someone-elses", NOW.plus(Duration.ofDays(10)), null).setUserId(UuidV7.generate());

    // when / then: silently, in the same words as an unknown token, so the response cannot be
    // used to test whether a guessed value is a live token belonging to somebody
    service.logout(user.getId(), new RefreshRequest("someone-elses"));
    verify(refreshTokenRepository, never()).revokeFamily(any(), any());
  }

  @Test
  void should_succeedSilently_when_loggingOutWithAnUnknownToken() {
    // given
    given(refreshTokenRepository.findByTokenHash(anyString())).willReturn(Optional.empty());

    // when / then: logout is idempotent — a client clearing a stale token must not see an error
    service.logout(user.getId(), new RefreshRequest("already-gone"));
    verify(refreshTokenRepository, never()).revokeFamily(any(), any());
  }
}
