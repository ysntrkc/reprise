package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.reprise.auth.RefreshTokenRevoker;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.dto.request.ChangePasswordRequest;
import com.reprise.user.dto.request.UpdateProfileRequest;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  @Mock private UserRepository userRepository;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private RefreshTokenRevoker refreshTokenRevoker;
  @Mock private CredentialsChangeRecorder credentialsChangeRecorder;
  @Mock private UserMapper userMapper;

  private UserService service;
  private User user;

  @BeforeEach
  void setUp() {
    service =
        new UserService(
            userRepository,
            passwordEncoder,
            refreshTokenRevoker,
            credentialsChangeRecorder,
            userMapper,
            Clock.fixed(NOW, ZoneOffset.UTC));
    user = new User();
    user.setId(UuidV7.generate());
    user.setEmail("user@example.com");
    user.setPasswordHash("$2a$12$stored");
    user.setDisplayName("Original Name");
    user.setLocale("en-GB");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setTimezone("Europe/Istanbul");
    user.setRole(Role.USER);
    given(userRepository.findById(user.getId())).willReturn(Optional.of(user));
    given(userRepository.save(any(User.class))).willAnswer(call -> call.getArgument(0));
  }

  @Test
  void should_changeOnlyTheFieldsProvided_when_profileIsPatched() {
    // given: a patch naming one field
    var request = new UpdateProfileRequest("New Name", null, null, null);

    // when
    service.updateProfile(user.getId(), request);

    // then: absent fields are untouched, not blanked
    assertThat(user.getDisplayName()).isEqualTo("New Name");
    assertThat(user.getLocale()).isEqualTo("en-GB");
    assertThat(user.getUnitSystem()).isEqualTo(UnitSystem.METRIC);
    assertThat(user.getTimezone()).isEqualTo("Europe/Istanbul");
  }

  @Test
  void should_changeEveryFieldProvided_when_profileIsPatched() {
    // given
    var request =
        new UpdateProfileRequest("Renamed", "tr-TR", UnitSystem.IMPERIAL, "Europe/London");

    // when
    service.updateProfile(user.getId(), request);

    // then
    assertThat(user.getDisplayName()).isEqualTo("Renamed");
    assertThat(user.getLocale()).isEqualTo("tr-TR");
    assertThat(user.getUnitSystem()).isEqualTo(UnitSystem.IMPERIAL);
    assertThat(user.getTimezone()).isEqualTo("Europe/London");
  }

  @Test
  void should_neverChangeEmailOrRole_when_profileIsPatched() {
    // given / when: the patch DTO has no such field, so privilege cannot be self-granted
    service.updateProfile(user.getId(), new UpdateProfileRequest("Renamed", null, null, null));

    // then
    assertThat(user.getEmail()).isEqualTo("user@example.com");
    assertThat(user.getRole()).isEqualTo(Role.USER);
  }

  @Test
  void should_replaceTheHashAndEndEverySession_when_passwordIsChanged() {
    // given
    given(passwordEncoder.matches("current", "$2a$12$stored")).willReturn(true);
    given(passwordEncoder.encode("a brand new password")).willReturn("$2a$12$fresh");

    // when
    service.changePassword(
        user.getId(), new ChangePasswordRequest("current", "a brand new password"));

    // then: changing a password is what someone does when they fear compromise
    assertThat(user.getPasswordHash()).isEqualTo("$2a$12$fresh");
    verify(refreshTokenRevoker).revokeAllForUser(user.getId(), NOW);
  }

  @Test
  void should_stampTheCredential_when_passwordIsChanged() {
    // given: revoking the refresh tokens ends every session the account can renew, but not the
    // access token the caller is holding as they make this very request — that one is a signed
    // bearer credential no table is consulted for, and it stays usable for the rest of its
    // fifteen minutes unless the row records that the credential moved underneath it
    given(passwordEncoder.matches("current", "$2a$12$stored")).willReturn(true);
    given(passwordEncoder.encode("a brand new password")).willReturn("$2a$12$fresh");

    // when
    service.changePassword(
        user.getId(), new ChangePasswordRequest("current", "a brand new password"));

    // then: through the recorder, never the setter — the cached copy of the column has to be
    // dropped with it, and one call is what makes that impossible to forget
    verify(credentialsChangeRecorder).recordChange(user, NOW);
  }

  @Test
  void should_stampNothing_when_theCurrentPasswordIsWrong() {
    // given
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(false);

    // when / then: a refused attempt must not end the owner's own sessions
    assertThatThrownBy(
            () ->
                service.changePassword(
                    user.getId(), new ChangePasswordRequest("guess", "a brand new password")))
        .isInstanceOf(IncorrectCurrentPasswordException.class);
    verify(credentialsChangeRecorder, never()).recordChange(any(), any());
  }

  @Test
  void should_rejectTheChange_when_theCurrentPasswordIsWrong() {
    // given
    given(passwordEncoder.matches(anyString(), anyString())).willReturn(false);

    // when / then: a stolen access token must not be enough to take the account over
    assertThatThrownBy(
            () ->
                service.changePassword(
                    user.getId(), new ChangePasswordRequest("guess", "a brand new password")))
        .isInstanceOf(IncorrectCurrentPasswordException.class);
    assertThat(user.getPasswordHash()).isEqualTo("$2a$12$stored");
    verify(refreshTokenRevoker, never()).revokeAllForUser(any(), any());
  }

  @Test
  void should_refuseAsUnauthenticated_when_thePrincipalNoLongerResolves() {
    // given: a signed token whose subject has no row. Every route here is /me, so the id came
    // from the principal and never from a path — "not found" would be a statement about the
    // caller's own credential, and the contract documents 200/401 for all three.
    UUID unknown = UuidV7.generate();
    given(userRepository.findById(unknown)).willReturn(Optional.empty());

    // when / then: the same refusal on all three, in the same words the entry point uses for a
    // missing token, so nothing here tells "your account is gone" from "your token is not good"
    assertThatThrownBy(() -> service.profile(unknown))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Authentication is required");
    assertThatThrownBy(
            () -> service.updateProfile(unknown, new UpdateProfileRequest("New", null, null, null)))
        .isInstanceOf(UnauthenticatedException.class);
    assertThatThrownBy(
            () ->
                service.changePassword(
                    unknown, new ChangePasswordRequest("current", "a brand new password")))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_endEverySessionBeforeItWritesAnything_when_passwordIsChanged() {
    // given: revokeAllForUser sweeps every family this user has, so it cannot take the
    // per-family lock and needs the per-user one — and that lock has to be held before this
    // transaction touches a row. The moment the loaded user is made dirty, the next statement
    // auto-flushes an UPDATE on users, and a transaction holding that row while it waits for
    // the user lock closes the deadlock cycle RefreshTokenRepository.lockUser documents.
    given(passwordEncoder.matches("current", "$2a$12$stored")).willReturn(true);
    given(passwordEncoder.encode("a brand new password")).willReturn("$2a$12$fresh");

    // when
    service.changePassword(
        user.getId(), new ChangePasswordRequest("current", "a brand new password"));

    // then: the sweep is asked for before the entity is dirtied or saved
    // and the stamp is written with the hash, on the far side of that same lock: setting it
    // dirties the row exactly as the hash does, so a stamp before the sweep is the same deadlock
    // edge by another name.
    InOrder order =
        inOrder(refreshTokenRevoker, passwordEncoder, credentialsChangeRecorder, userRepository);
    order.verify(refreshTokenRevoker).revokeAllForUser(user.getId(), NOW);
    order.verify(passwordEncoder).encode("a brand new password");
    order.verify(credentialsChangeRecorder).recordChange(user, NOW);
    order.verify(userRepository).save(user);
  }
}
