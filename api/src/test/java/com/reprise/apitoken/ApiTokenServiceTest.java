package com.reprise.apitoken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import com.reprise.auth.TokenHasher;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class ApiTokenServiceTest {
  @Mock private ApiTokenRepository tokens;
  @Mock private UserRepository users;
  @Mock private ApiTokenToucher toucher;

  private final Clock clock = Clock.fixed(Instant.parse("2026-09-29T10:00:00Z"), ZoneOffset.UTC);
  private static final Instant CREDENTIALS = Instant.parse("2026-09-01T12:00:00.123456Z");
  private static final long STAMP = 1788264000123456L;
  private ApiTokenService service;

  @BeforeEach
  void setUp() {
    service = new ApiTokenService(tokens, users, toucher, clock);
  }

  @Test
  void should_hashTheWholeRawValue_when_aTokenIsCreated() {
    // given
    UUID owner = UUID.randomUUID();
    User user = new User();
    user.setId(owner);
    ReflectionTestUtils.setField(user, "credentialsChangedAt", CREDENTIALS);
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(user));
    given(tokens.countLiveByUserId(owner, clock.instant())).willReturn(0L);
    given(tokens.save(any(ApiToken.class))).willAnswer(invocation -> invocation.getArgument(0));
    // when
    CreatedToken created =
        service.create(owner, STAMP, "  Assistant  ", Set.of(ApiScope.SESSIONS_READ), null);
    // then
    assertThat(created.raw()).startsWith("rpr_live_").hasSize(52);
    assertThat(created.row().getTokenHash()).isEqualTo(TokenHasher.sha256Hex(created.raw()));
    assertThat(created.row().getTokenPrefix()).isEqualTo(created.raw().substring(9, 17));
    assertThat(created.row().getName()).isEqualTo("Assistant");
    assertThat(created.row().getExpiresAt()).isEqualTo(clock.instant().plus(90, ChronoUnit.DAYS));
    InOrder order = inOrder(users, tokens);
    order.verify(users).findByIdForUpdate(owner);
    order.verify(tokens).countLiveByUserId(owner, clock.instant());
    order.verify(tokens).save(any(ApiToken.class));
  }

  @Test
  void should_refuseCreation_when_userIsMissingOrPendingDeletion() {
    // given
    UUID owner = UUID.randomUUID();
    given(users.findByIdForUpdate(owner)).willReturn(Optional.empty());
    // when/then
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "Assistant", Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(UnauthenticatedException.class);
    verify(tokens, never()).save(any());
  }

  @Test
  void should_refuseCreation_when_deletionIsPending() {
    // given
    UUID owner = UUID.randomUUID();
    User user = new User();
    ReflectionTestUtils.setField(user, "credentialsChangedAt", CREDENTIALS);
    user.setDeletionRequestedAt(clock.instant());
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(user));
    // when/then
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "Assistant", Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(BusinessRuleException.class);
    verify(tokens, never()).save(any());
  }

  @Test
  void should_refuseCreation_when_tenLiveTokensExist() {
    // given
    UUID owner = UUID.randomUUID();
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(userWithCredentials()));
    given(tokens.countLiveByUserId(owner, clock.instant())).willReturn(10L);
    // when/then
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "Assistant", Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(BusinessRuleException.class);
    verify(tokens, never()).save(any());
  }

  @Test
  void should_acceptBothSymptomScopes_when_creatingToken() {
    // given
    UUID owner = UUID.randomUUID();
    User user = new User();
    user.setId(owner);
    ReflectionTestUtils.setField(user, "credentialsChangedAt", CREDENTIALS);
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(user));
    given(tokens.countLiveByUserId(owner, clock.instant())).willReturn(0L);
    given(tokens.save(any(ApiToken.class))).willAnswer(invocation -> invocation.getArgument(0));
    // when
    CreatedToken created =
        service.create(
            owner, STAMP, "Diary", Set.of(ApiScope.SYMPTOMS_READ, ApiScope.SYMPTOMS_WRITE), null);
    // then
    assertThat(created.row().getScopes())
        .containsExactlyInAnyOrder(ApiScope.SYMPTOMS_READ, ApiScope.SYMPTOMS_WRITE);
  }

  @Test
  void should_acceptPlacesRead_when_creatingToken() {
    // given
    UUID owner = UUID.randomUUID();
    User user = new User();
    user.setId(owner);
    ReflectionTestUtils.setField(user, "credentialsChangedAt", CREDENTIALS);
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(user));
    given(tokens.countLiveByUserId(owner, clock.instant())).willReturn(0L);
    given(tokens.save(any(ApiToken.class))).willAnswer(invocation -> invocation.getArgument(0));
    // when
    CreatedToken created =
        service.create(owner, STAMP, "Assistant", Set.of(ApiScope.PLACES_READ), null);
    // then
    assertThat(created.row().getScopes()).containsExactly(ApiScope.PLACES_READ);
  }

  @Test
  void should_validateNameScopesAndExpiry_when_creating() {
    // given
    UUID owner = UUID.randomUUID();
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(userWithCredentials()));
    // when/then
    assertThatThrownBy(() -> service.create(owner, STAMP, "  ", Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "x".repeat(81), Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.create(owner, STAMP, "Name", Set.of(), 30))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "Name", Set.of(ApiScope.SESSIONS_READ), 0))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(
            () -> service.create(owner, STAMP, "Name", Set.of(ApiScope.SESSIONS_READ), 366))
        .isInstanceOf(InvalidRequestException.class);
    verify(tokens, never()).save(any());
  }

  @Test
  void should_refuse_when_theCredentialsChangedWhileWaitingForTheLock() {
    // given
    UUID owner = UUID.randomUUID();
    User user = userWithCredentials();
    given(users.findByIdForUpdate(owner)).willReturn(Optional.of(user));
    // when / then
    assertThatThrownBy(
            () -> service.create(owner, STAMP - 1, "Assistant", Set.of(ApiScope.SESSIONS_READ), 30))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Authentication is required");
    verify(tokens, never()).save(any());
  }

  private static User userWithCredentials() {
    User user = new User();
    ReflectionTestUtils.setField(user, "credentialsChangedAt", CREDENTIALS);
    return user;
  }

  @Test
  void should_revokeOnlyAnOwnedToken_andAcceptAlreadyRevoked() {
    // given
    UUID owner = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    ApiToken token = new ApiToken();
    token.setUserId(owner);
    token.setRevokedAt(clock.instant());
    given(tokens.findById(id)).willReturn(Optional.of(token));
    // when
    service.revoke(owner, id);
    // then
    verify(tokens, never()).revoke(any(), any(), any());
    assertThatThrownBy(() -> service.revoke(UUID.randomUUID(), id))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_return404_when_tokenDoesNotExist() {
    // given
    UUID id = UUID.randomUUID();
    // when/then
    assertThatThrownBy(() -> service.revoke(UUID.randomUUID(), id))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_revokeLiveToken_when_itBelongsToOwner() {
    // given
    UUID owner = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    ApiToken token = new ApiToken();
    token.setUserId(owner);
    given(tokens.findById(id)).willReturn(Optional.of(token));
    // when
    service.revoke(owner, id);
    // then
    verify(tokens).revoke(id, owner, clock.instant());
  }

  @Test
  void should_revokeAllInTheCallerPath_when_requested() {
    // given
    UUID owner = UUID.randomUUID();
    // when
    service.revokeAll(owner);
    // then
    verify(tokens).revokeAll(owner, clock.instant());
  }

  @Test
  void should_authenticateLiveToken_andTouchIt() {
    // given
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UUID.randomUUID());
    token.setUserId(UUID.randomUUID());
    token.setScopes(Set.of(ApiScope.SESSIONS_READ));
    token.setExpiresAt(clock.instant().plusSeconds(1));
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(raw))).willReturn(Optional.of(token));
    // when
    Optional<AuthenticatedToken> result = service.authenticate(raw);
    // then
    assertThat(result)
        .contains(
            new AuthenticatedToken(
                token.getId(), token.getUserId(), Set.of(ApiScope.SESSIONS_READ)));
    verify(toucher).touch(token.getId(), clock.instant());
  }

  @Test
  void should_refuseExpiredRevokedAndMalformedTokens_withoutTouching() {
    // given
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken expired = new ApiToken();
    expired.setExpiresAt(clock.instant());
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(raw))).willReturn(Optional.of(expired));
    // when/then
    assertThat(service.authenticate(raw)).isEmpty();
    assertThat(service.authenticate("wrong-prefix")).isEmpty();
    verify(toucher, never()).touch(any(), any());
  }

  @Test
  void should_refuseRevokedToken_withoutTouching() {
    // given
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken revoked = new ApiToken();
    revoked.setExpiresAt(clock.instant().plusSeconds(1));
    revoked.setRevokedAt(clock.instant());
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(raw))).willReturn(Optional.of(revoked));
    // when/then
    assertThat(service.authenticate(raw)).isEmpty();
    verify(toucher, never()).touch(any(), any());
  }

  @Test
  void should_authenticate_when_recordingLastUseFails() {
    // given
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UUID.randomUUID());
    token.setUserId(UUID.randomUUID());
    token.setScopes(Set.of(ApiScope.SESSIONS_READ));
    token.setExpiresAt(clock.instant().plusSeconds(1));
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(raw))).willReturn(Optional.of(token));
    doThrow(new DataAccessResourceFailureException("down"))
        .when(toucher)
        .touch(token.getId(), clock.instant());
    // when
    Optional<AuthenticatedToken> result = service.authenticate(raw);
    // then
    assertThat(result)
        .contains(
            new AuthenticatedToken(
                token.getId(), token.getUserId(), Set.of(ApiScope.SESSIONS_READ)));
    verify(toucher).touch(token.getId(), clock.instant());
  }

  @Test
  void should_propagateTheLookupFailure_when_theDatabaseIsDown() {
    // given
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(raw)))
        .willThrow(new DataAccessResourceFailureException("down"));
    // when/then
    assertThatThrownBy(() -> service.authenticate(raw)).isInstanceOf(DataAccessException.class);
    verify(toucher, never()).touch(any(), any());
  }
}
