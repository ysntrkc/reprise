package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.reprise.auth.dto.request.LoginRequest;
import com.reprise.auth.dto.request.RegisterRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.place.PlaceSeeder;
import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.Role;
import com.reprise.user.TestUsers;
import com.reprise.user.UnitSystem;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthServiceTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  /** What {@link #existingUser} stores, and so what a re-read of an unchanged row answers. */
  private static final String STORED_HASH = "$2a$12$stored";

  /** When {@link #existingUser}'s credential was set — long before this login. */
  private static final Instant STAMPED_AT = Instant.parse("2026-07-01T08:00:00.111222Z");

  /**
   * What {@link TokenPairIssuer} answers. What a pair is made of is that class's own test; every
   * assertion here is about whether one is minted at all, and for whom.
   */
  private static final TokenPairResponse PAIR =
      new TokenPairResponse("access-token", "refresh-token", 900, null);

  @Mock private UserRepository userRepository;
  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private InviteService inviteService;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private TokenPairIssuer tokenPairIssuer;
  @Mock private CredentialsChangeRecorder credentialsChangeRecorder;
  @Mock private PlaceSeeder placeSeeder;

  private AuthService service;

  @BeforeEach
  void setUp() {
    service =
        new AuthService(
            userRepository,
            refreshTokenRepository,
            inviteService,
            passwordEncoder,
            credentialsChangeRecorder,
            tokenPairIssuer,
            placeSeeder,
            CLOCK);
    given(passwordEncoder.encode(anyString())).willReturn("$2a$12$encoded");
    // The real recorder sets the field it is handed; a mock that did not would let the
    // registration test below assert a claim of null and call it agreement.
    willAnswer(
            call -> {
              TestUsers.stampCredentials(call.getArgument(0), call.getArgument(1));
              return null;
            })
        .given(credentialsChangeRecorder)
        .recordChange(any(User.class), any(Instant.class));
    given(tokenPairIssuer.issue(any(), any(), any())).willReturn(PAIR);
    given(userRepository.saveAndFlush(any(User.class))).willAnswer(call -> call.getArgument(0));
    // The re-read login performs under the user lock, answering with the hash every account
    // built by existingUser() carries — so the default here is "nothing changed under us".
    given(userRepository.findPasswordHashById(any())).willReturn(Optional.of(STORED_HASH));
  }

  private User existingUser(String email) {
    User user = new User();
    user.setId(UuidV7.generate());
    user.setEmail(email);
    user.setPasswordHash(STORED_HASH);
    TestUsers.stampCredentials(user, STAMPED_AT);
    user.setDisplayName("Existing");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setRole(Role.USER);
    return user;
  }

  @Test
  void should_createAnAdministrator_when_registeringWithTheBootstrapCode() {
    // given
    given(inviteService.isBootstrapCode("first-admin")).willReturn(true);

    // when
    service.register(
        new RegisterRequest("first-admin", "owner@example.com", "correct horse", "Owner"), "junit");

    // then: the first account owns the system, so it must be able to invite the rest
    ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
    verify(inviteService, never()).requireOpenInvite(anyString(), anyString());
  }

  @Test
  void should_createAnOrdinaryUserAndConsumeTheInvite_when_registeringWithAnInvite() {
    // given
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    given(inviteService.isBootstrapCode(anyString())).willReturn(false);
    given(inviteService.requireOpenInvite("rpi_code", "friend@example.com")).willReturn(invite);

    // when
    service.register(
        new RegisterRequest("rpi_code", "friend@example.com", "correct horse", "Friend"), "junit");

    // then
    ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getRole()).isEqualTo(Role.USER);
    // The seat is consumed in the same transaction that creates the account.
    verify(inviteService).markAccepted(invite, saved.getValue().getId());
    // Seeded for the account that was actually created, not some other id.
    verify(placeSeeder).seedDefaults(saved.getValue().getId());
  }

  @Test
  void should_storeOnlyAHash_when_userRegisters() {
    // given
    given(inviteService.isBootstrapCode(anyString())).willReturn(true);

    // when
    service.register(
        new RegisterRequest("first-admin", "owner@example.com", "correct horse", "Owner"), "junit");

    // then
    ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getPasswordHash()).isEqualTo("$2a$12$encoded");
    assertThat(saved.getValue().getPasswordHash()).isNotEqualTo("correct horse");
  }

  @Test
  void should_rejectRegistration_when_theEmailIsAlreadyTaken() {
    // given
    given(inviteService.isBootstrapCode(anyString())).willReturn(false);
    given(inviteService.requireOpenInvite(anyString(), anyString())).willReturn(new Invite());
    given(userRepository.findByEmail("taken@example.com"))
        .willReturn(Optional.of(existingUser("taken@example.com")));

    // when / then: same exception type and message as an invalid invite, so registration
    // cannot be used to discover who already has an account
    assertThatThrownBy(
            () ->
                service.register(
                    new RegisterRequest("rpi_code", "taken@example.com", "pw", "Dup"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(userRepository, never()).saveAndFlush(any());
  }

  @Test
  void should_refuseInTheSameWordsAsABadInvite_when_theEmailIsAlreadyTaken() {
    // given
    given(inviteService.isBootstrapCode(anyString())).willReturn(false);
    given(inviteService.requireOpenInvite(anyString(), anyString())).willReturn(new Invite());
    given(userRepository.findByEmail("taken@example.com"))
        .willReturn(Optional.of(existingUser("taken@example.com")));

    // when / then: the message is the invite refusal itself, not a paraphrase of it — two
    // wordings would let anyone holding one open invite probe which addresses have accounts
    assertThatThrownBy(
            () ->
                service.register(
                    new RegisterRequest("rpi_code", "taken@example.com", "pw", "Dup"), "junit"))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(InviteService.REFUSAL);
  }

  @Test
  void should_refuseInTheSameWordsAsABadInvite_when_theAddressIsTakenAtTheInsert() {
    // given: two registrations for one address both pass the duplicate check — under READ
    // COMMITTED neither can see the other's uncommitted row — and the loser meets the unique
    // index instead
    given(inviteService.isBootstrapCode(anyString())).willReturn(false);
    given(inviteService.requireOpenInvite(anyString(), anyString())).willReturn(new Invite());
    given(userRepository.findByEmail("taken@example.com")).willReturn(Optional.empty());
    given(userRepository.saveAndFlush(any(User.class))).willThrow(violationOf("idx_users_email"));

    // when / then: the invite refusal, in its own words. Letting the violation out answers 500
    // where every other refusal this endpoint makes answers 401, which is the one distinction
    // constraint 16 forbids that a caller can provoke on purpose.
    assertThatThrownBy(
            () ->
                service.register(
                    new RegisterRequest("rpi_code", "taken@example.com", "pw", "Dup"), "junit"))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(InviteService.REFUSAL)
        // and: the violation is not carried along as a cause. Every handler that logs a cause
        // chain would print the address with it, and constraint 17 has no level qualifier.
        .hasNoCause();
  }

  @Test
  void should_escapeUntouched_when_theInsertBreaksSomeOtherConstraint() {
    // given: a violation of anything but the email index — a column check, a foreign key, a NOT
    // NULL. None of those is "this address is taken"; every one of them is a bug here.
    given(inviteService.isBootstrapCode(anyString())).willReturn(true);
    given(userRepository.saveAndFlush(any(User.class)))
        .willThrow(violationOf("ck_users_display_name"));

    // when / then: a catch wide enough to take any DataIntegrityViolationException would answer
    // this caller with the documented 401 and lose the fault entirely — registration silently
    // refusing everyone, with the refusal that says nothing about why
    assertThatThrownBy(
            () ->
                service.register(
                    new RegisterRequest("boot", "new@example.com", "pw", "New"), "junit"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  /** A unique violation shaped the way Spring's translation of Hibernate's really is. */
  private static DataIntegrityViolationException violationOf(String constraint) {
    return new DataIntegrityViolationException(
        "could not execute statement; constraint [" + constraint + "]",
        new ConstraintViolationException(
            "could not execute statement",
            new SQLException("Detail: Key (email)=(Taken@Example.com) already exists.", "23505"),
            constraint));
  }

  @Test
  void should_flushTheInsertItself_when_registering() {
    // given
    given(inviteService.isBootstrapCode(anyString())).willReturn(true);

    // when
    service.register(new RegisterRequest("boot", "new@example.com", "pw", "New"), "junit");

    // then: the flush is what puts the unique violation inside this transaction's method body,
    // where it can become the documented refusal. Left to the commit it is raised after the
    // service has returned, by the transaction manager, where no catch here can reach it — and
    // the caller gets the 500 the test above exists to prevent.
    verify(userRepository).saveAndFlush(any(User.class));
  }

  @Test
  void should_leaveTheSeatOpen_when_registrationIsRefusedForADuplicateEmail() {
    // given
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    given(inviteService.isBootstrapCode(anyString())).willReturn(false);
    given(inviteService.requireOpenInvite(anyString(), anyString())).willReturn(invite);
    given(userRepository.findByEmail("taken@example.com"))
        .willReturn(Optional.of(existingUser("taken@example.com")));

    // when / then: a refused attempt must not burn the invitation of whoever holds it
    assertThatThrownBy(
            () ->
                service.register(
                    new RegisterRequest("rpi_code", "taken@example.com", "pw", "Dup"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(inviteService, never()).markAccepted(any(), any());
  }

  @Test
  void should_bindTheRefreshTokenToTheNewAccount_when_registrationSucceeds() {
    // given
    given(inviteService.isBootstrapCode(anyString())).willReturn(true);

    // when
    var response =
        service.register(
            new RegisterRequest("first-admin", "owner@example.com", "correct horse", "Owner"),
            "junit");

    // then: the caller is logged in as the account it just created, not as nobody. What a pair
    // is made of is TokenPairIssuerTest; what matters here is which account it is minted for.
    ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(savedUser.capture());
    verify(tokenPairIssuer).issue(eq(savedUser.getValue()), any(UUID.class), eq("junit"));
    assertThat(response).isSameAs(PAIR);
  }

  @Test
  void should_stampTheNewAccountBeforeItMints_when_registrationSucceeds() {
    // given: registration sets a credential, so it is the account's first stamp — and the pair
    // it returns has to work immediately. If the row and the token disagree by so much as a
    // microsecond, the caller is registered and instantly unauthenticated.
    given(inviteService.isBootstrapCode(anyString())).willReturn(true);

    // when
    service.register(
        new RegisterRequest("first-admin", "owner@example.com", "correct horse", "Owner"), "junit");

    // then
    ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
    verify(userRepository).saveAndFlush(saved.capture());
    verify(credentialsChangeRecorder).recordChange(saved.getValue(), NOW);
    assertThat(saved.getValue().getCredentialsChangedAt()).isEqualTo(NOW);
    // and the pair is minted from that same instance, after it was stamped — which is what makes
    // the token it returns usable rather than refused on its owner's first request
    verify(tokenPairIssuer).issue(eq(saved.getValue()), any(UUID.class), eq("junit"));
  }

  @Test
  void should_mintFromTheLoadedRow_when_loginSucceeds() {
    // given: the value the row already holds, taken from the entity this transaction loaded
    // rather than read again — the login re-reads the hash under the lock, and the hash and the
    // stamp are written together, so an unchanged hash is an unchanged stamp
    User user = existingUser("user@example.com");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));
    given(passwordEncoder.matches("correct horse", STORED_HASH)).willReturn(true);

    // when
    service.login(new LoginRequest("user@example.com", "correct horse"), "junit");

    // then: the loaded row is handed on as it stands — the login re-reads the hash under the
    // lock, and the hash and the stamp are written together, so an unchanged hash is an
    // unchanged stamp and nothing here has to read the column again
    ArgumentCaptor<User> minted = ArgumentCaptor.forClass(User.class);
    verify(tokenPairIssuer).issue(minted.capture(), any(UUID.class), eq("junit"));
    assertThat(minted.getValue().getCredentialsChangedAt()).isEqualTo(STAMPED_AT);
    verify(credentialsChangeRecorder, never()).recordChange(any(), any());
  }

  @Test
  void should_returnATokenPair_when_credentialsAreCorrect() {
    // given
    User user = existingUser("user@example.com");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));
    given(passwordEncoder.matches("correct horse", STORED_HASH)).willReturn(true);

    // when
    var response = service.login(new LoginRequest("user@example.com", "correct horse"), "junit");

    // then: a new family, because this is a new session rather than a rotation of one
    ArgumentCaptor<UUID> family = ArgumentCaptor.forClass(UUID.class);
    verify(tokenPairIssuer).issue(eq(user), family.capture(), eq("junit"));
    assertThat(family.getValue()).isNotNull();
    assertThat(response).isSameAs(PAIR);
  }

  @Test
  void should_rejectLogin_when_thePasswordIsWrong() {
    // given
    given(userRepository.findByEmail("user@example.com"))
        .willReturn(Optional.of(existingUser("user@example.com")));
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(false);

    // when / then
    assertThatThrownBy(() -> service.login(new LoginRequest("user@example.com", "wrong"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(tokenPairIssuer, never()).issue(any(), any(), any());
  }

  @Test
  void should_mintNothing_when_theStoredHashChangesDuringTheVerification() {
    // given: the password was right when it was read and replaced before it was checked — a
    // reset or a PUT /users/me/password committing inside the 200 ms bcrypt spends
    User user = existingUser("user@example.com");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));
    given(passwordEncoder.matches("correct horse", STORED_HASH)).willReturn(true);
    // The reference refusal, stubbed rather than left to an unstubbed default: constraint 16 is
    // about a stale password being indistinguishable from a *wrong* one, so the comparison has to
    // be against a real wrong-password refusal on a real account, not an unknown address.
    given(passwordEncoder.matches("not my password", STORED_HASH)).willReturn(false);
    given(userRepository.findPasswordHashById(user.getId()))
        .willReturn(Optional.of("$2a$12$replaced"));

    // when / then: a token minted here would be a thirty-day session behind the sweep that
    // password change just performed, alive on a credential its owner has retired
    assertThatThrownBy(
            () -> service.login(new LoginRequest("user@example.com", "correct horse"), "junit"))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(refusalOfLogin("user@example.com", "not my password"));
    verify(tokenPairIssuer, never()).issue(any(), any(), any());
  }

  @Test
  void should_mintNothing_when_theAccountVanishesDuringTheVerification() {
    // given: the row is gone by the time the lock is held — a purge, or a delete racing a login
    User user = existingUser("user@example.com");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(true);
    given(userRepository.findPasswordHashById(user.getId())).willReturn(Optional.empty());

    // when / then: no row is not "unchanged", so it must refuse rather than fall through
    assertThatThrownBy(
            () -> service.login(new LoginRequest("user@example.com", "correct horse"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);
    verify(tokenPairIssuer, never()).issue(any(), any(), any());
  }

  @Test
  void should_lockTheUserBeforeItReadsOrWrites_when_loginSucceeds() {
    // given
    User user = existingUser("user@example.com");
    given(userRepository.findByEmail("user@example.com")).willReturn(Optional.of(user));
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(true);

    // when
    service.login(new LoginRequest("user@example.com", "correct horse"), "junit");

    // then: lock, then re-read, then write. The re-read outside the lock answers a question that
    // is stale by the next statement, and the write outside it lands behind a sweep in flight —
    // this order is the whole of the fix, and nothing else in the method pins it.
    InOrder inOrder = inOrder(refreshTokenRepository, userRepository, tokenPairIssuer);
    inOrder.verify(refreshTokenRepository).lockUser(user.getId());
    inOrder.verify(userRepository).findPasswordHashById(user.getId());
    inOrder.verify(tokenPairIssuer).issue(eq(user), any(UUID.class), anyString());
  }

  @Test
  void should_takeNoUserLock_when_theCredentialIsRefused() {
    // given
    given(userRepository.findByEmail("user@example.com"))
        .willReturn(Optional.of(existingUser("user@example.com")));
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(false);

    // when
    assertThatThrownBy(() -> service.login(new LoginRequest("user@example.com", "wrong"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);

    // then: an anonymous caller must not be able to make a stranger's account contend on a lock
    // by guessing at it — the refusal happens before anything is taken
    verify(refreshTokenRepository, never()).lockUser(any(UUID.class));
  }

  @Test
  void should_stillHashAPassword_when_theEmailIsUnknown() {
    // given: no such account
    given(userRepository.findByEmail("ghost@example.com")).willReturn(Optional.empty());

    // when
    assertThatThrownBy(() -> service.login(new LoginRequest("ghost@example.com", "any"), "junit"))
        .isInstanceOf(UnauthenticatedException.class);

    // then: a comparison still runs, so response time does not reveal whether the account
    // exists. Skipping it here is the classic account-enumeration timing oracle.
    verify(passwordEncoder).matches(anyString(), anyString());
  }

  @Test
  void should_refuseAnUnknownEmailInTheSameWordsAsAWrongPassword_when_loginFails() {
    // given
    given(userRepository.findByEmail("ghost@example.com")).willReturn(Optional.empty());
    given(userRepository.findByEmail("user@example.com"))
        .willReturn(Optional.of(existingUser("user@example.com")));
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(false);

    // when
    String unknownEmail = refusalOfLogin("ghost@example.com");
    String wrongPassword = refusalOfLogin("user@example.com");

    // then: constant time is only half of it — the words have to match too
    assertThat(unknownEmail).isEqualTo(wrongPassword);
  }

  private String refusalOfLogin(String email) {
    return refusalOfLogin(email, "whatever");
  }

  private String refusalOfLogin(String email, String password) {
    try {
      service.login(new LoginRequest(email, password), "junit");
      throw new AssertionError("expected " + email + " to be refused");
    } catch (UnauthenticatedException e) {
      return e.getMessage();
    }
  }
}
