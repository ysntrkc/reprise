package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.reprise.apitoken.ApiTokenRevoker;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.notification.EmailSender;
import com.reprise.oauth.OAuthGrantRevoker;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class AccountDeletionServiceTest {

  private static final Instant FROZEN = Instant.parse("2026-09-01T10:00:00Z");

  @Mock private UserRepository userRepository;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private ApplicationEventPublisher events;
  @Mock private EmailSender emailSender;
  @Mock private ApiTokenRevoker apiTokenRevoker;
  @Mock private OAuthGrantRevoker oauthGrantRevoker;

  private final Clock clock = Clock.fixed(FROZEN, ZoneOffset.UTC);
  private AccountDeletionService service;
  private DeletionNoticeListener listener;

  @BeforeEach
  void setUp() {
    service =
        new AccountDeletionService(
            userRepository, passwordEncoder, events, clock, apiTokenRevoker, oauthGrantRevoker);
    listener = new DeletionNoticeListener(emailSender);
  }

  @Test
  void should_throwUnauthenticated_when_userNotFound() {
    // Given
    UUID userId = UUID.randomUUID();
    when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.empty());

    // When / Then
    assertThatThrownBy(() -> service.request(userId, "password"))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Authentication is required");
    verifyNoInteractions(events);
  }

  @Test
  void should_throw403_when_passwordIncorrect() {
    // Given
    UUID userId = UUID.randomUUID();
    User user = buildUser(userId, "ada@example.com", "correct-hash", Role.USER, null);
    when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
    when(passwordEncoder.matches("wrong-password", "correct-hash")).thenReturn(false);

    // When / Then
    assertThatThrownBy(() -> service.request(userId, "wrong-password"))
        .isInstanceOf(IncorrectCurrentPasswordException.class)
        .hasMessage("Current password is incorrect");
    verifyNoInteractions(events, apiTokenRevoker, oauthGrantRevoker);
    assertThat(user.getDeletionRequestedAt()).isNull();
  }

  @Test
  void should_scheduleDeletion_when_requestValid() {
    // Given
    UUID userId = UUID.randomUUID();
    User user = buildUser(userId, "ada@example.com", "correct-hash", Role.USER, null);
    when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
    when(passwordEncoder.matches("correct-password", "correct-hash")).thenReturn(true);

    // When
    DeletionScheduleResponse response = service.request(userId, "correct-password");

    // Then
    Instant expectedDue = FROZEN.plus(30, ChronoUnit.DAYS);
    assertThat(response.deletionScheduledFor()).isEqualTo(expectedDue);
    assertThat(user.getDeletionRequestedAt()).isEqualTo(FROZEN);
    verify(userRepository).save(user);

    ArgumentCaptor<DeletionNotice> captor = ArgumentCaptor.forClass(DeletionNotice.class);
    verify(events).publishEvent(captor.capture());
    assertThat(captor.getValue())
        .isEqualTo(new DeletionNotice(userId, "ada@example.com", expectedDue, false));
    InOrder order = inOrder(userRepository, apiTokenRevoker, oauthGrantRevoker, events);
    order.verify(userRepository).findByIdForUpdate(userId);
    order.verify(userRepository).save(user);
    order.verify(apiTokenRevoker).revokeAll(userId);
    order.verify(oauthGrantRevoker).revokeAll(userId);
    order.verify(events).publishEvent(any(DeletionNotice.class));
  }

  @Test
  void should_keepOriginalDate_when_requestIsRepeated() {
    // Given
    UUID userId = UUID.randomUUID();
    Instant existingDate = Instant.parse("2026-08-15T12:00:00Z");
    User user = buildUser(userId, "ada@example.com", "correct-hash", Role.USER, existingDate);
    when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
    when(passwordEncoder.matches("correct-password", "correct-hash")).thenReturn(true);

    // When / Then
    assertThatThrownBy(() -> service.request(userId, "correct-password"))
        .isInstanceOf(DuplicateResourceException.class)
        .hasMessage("Account deletion is already scheduled");
    assertThat(user.getDeletionRequestedAt()).isEqualTo(existingDate);
    verify(userRepository, never()).save(any());
    verifyNoInteractions(events);
  }

  @Test
  void should_refuseLastAdmin_when_deletionRequested() {
    // Given
    UUID adminId = UUID.randomUUID();
    User admin = buildUser(adminId, "admin@example.com", "correct-hash", Role.ADMIN, null);
    when(userRepository.findByIdForUpdate(adminId)).thenReturn(Optional.of(admin));
    when(passwordEncoder.matches("correct-password", "correct-hash")).thenReturn(true);
    when(userRepository.countByRole(Role.ADMIN)).thenReturn(1L);

    // When / Then
    assertThatThrownBy(() -> service.request(adminId, "correct-password"))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessage("The last administrator cannot delete their account");
    assertThat(admin.getDeletionRequestedAt()).isNull();
    verify(userRepository, never()).save(any());
    verifyNoInteractions(events);
  }

  @Test
  void should_scheduleDeletionForAdmin_when_anotherAdminExists() {
    // Given
    UUID adminId = UUID.randomUUID();
    User admin = buildUser(adminId, "admin@example.com", "correct-hash", Role.ADMIN, null);
    when(userRepository.findByIdForUpdate(adminId)).thenReturn(Optional.of(admin));
    when(passwordEncoder.matches("correct-password", "correct-hash")).thenReturn(true);
    when(userRepository.countByRole(Role.ADMIN)).thenReturn(2L);

    // When
    DeletionScheduleResponse response = service.request(adminId, "correct-password");

    // Then
    Instant expectedDue = FROZEN.plus(30, ChronoUnit.DAYS);
    assertThat(response.deletionScheduledFor()).isEqualTo(expectedDue);
    assertThat(admin.getDeletionRequestedAt()).isEqualTo(FROZEN);
    verify(userRepository).save(admin);
    verify(events)
        .publishEvent(new DeletionNotice(adminId, "admin@example.com", expectedDue, false));
  }

  @Test
  void should_cancelDeletion_when_scheduled() {
    // Given
    UUID userId = UUID.randomUUID();
    Instant existingDate = Instant.parse("2026-08-15T12:00:00Z");
    User user = buildUser(userId, "ada@example.com", "correct-hash", Role.USER, existingDate);
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));

    // When
    service.cancel(userId);

    // Then
    assertThat(user.getDeletionRequestedAt()).isNull();
    verify(userRepository).save(user);
    verify(events).publishEvent(new DeletionNotice(userId, "ada@example.com", null, true));
    verifyNoInteractions(apiTokenRevoker, oauthGrantRevoker);
  }

  @Test
  void should_throwNotFound_when_cancellationNotScheduled() {
    // Given
    UUID userId = UUID.randomUUID();
    User user = buildUser(userId, "ada@example.com", "correct-hash", Role.USER, null);
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));

    // When / Then
    assertThatThrownBy(() -> service.cancel(userId))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("No account deletion is scheduled");
    verify(userRepository, never()).save(any());
    verifyNoInteractions(events);
  }

  @Test
  void should_throwUnauthenticated_when_cancellingUserNotFound() {
    // Given
    UUID userId = UUID.randomUUID();
    when(userRepository.findById(userId)).thenReturn(Optional.empty());

    // When / Then
    assertThatThrownBy(() -> service.cancel(userId))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Authentication is required");
    verifyNoInteractions(events);
  }

  @Test
  void should_sendScheduledEmail_when_eventIsScheduled() {
    // Given
    UUID userId = UUID.randomUUID();
    Instant scheduledFor = Instant.parse("2026-10-01T10:00:00Z");
    DeletionNotice notice = new DeletionNotice(userId, "ada@example.com", scheduledFor, false);

    // When
    listener.onDeletionNotice(notice);

    // Then
    verify(emailSender)
        .send(
            "ada@example.com",
            "Reprise account deletion scheduled",
            "Your Reprise account will be deleted on 2026-10-01. If this wasn't you, sign in and cancel.");
  }

  @Test
  void should_sendCancellationEmail_when_eventIsCancelled() {
    // Given
    UUID userId = UUID.randomUUID();
    DeletionNotice notice = new DeletionNotice(userId, "ada@example.com", null, true);

    // When
    listener.onDeletionNotice(notice);

    // Then
    verify(emailSender)
        .send(
            "ada@example.com",
            "Reprise account deletion cancelled",
            "Your Reprise account deletion has been cancelled.");
  }

  @Test
  void should_redactEmailInToString_when_noticeRendered() {
    // Given
    UUID userId = UUID.randomUUID();
    DeletionNotice notice = new DeletionNotice(userId, "secret@example.com", FROZEN, false);

    // When
    String rendered = notice.toString();

    // Then
    assertThat(rendered)
        .doesNotContain("secret@example.com")
        .contains(userId.toString())
        .contains("email redacted");
  }

  @Test
  void should_waitForTheCommit_when_theListenerIsRegistered() throws Exception {
    // Given
    Method method =
        DeletionNoticeListener.class.getDeclaredMethod("onDeletionNotice", DeletionNotice.class);

    // When
    TransactionalEventListener annotation = method.getAnnotation(TransactionalEventListener.class);

    // Then
    assertThat(annotation).isNotNull();
    assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
    assertThat(annotation.fallbackExecution()).isFalse();
  }

  private User buildUser(
      UUID id, String email, String passwordHash, Role role, Instant deletionRequestedAt) {
    User user = new User();
    user.setId(id);
    user.setEmail(email);
    user.setPasswordHash(passwordHash);
    user.setDisplayName("Test User");
    user.setRole(role);
    user.setDeletionRequestedAt(deletionRequestedAt);
    return user;
  }
}
