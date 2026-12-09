package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.notification.EmailSender;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

class AccountDeletionIT extends AbstractIntegrationTest {

  private static final Instant FROZEN = Instant.parse("2026-09-01T10:00:00Z");

  @TestBean(name = "clock")
  private Clock clock;

  static Clock clock() {
    return Clock.fixed(FROZEN, ZoneOffset.UTC);
  }

  @MockitoBean private EmailSender emailSender;

  @Autowired private AccountDeletionService service;
  @Autowired private UserRepository userRepository;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private TransactionTemplate transactions;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_refuseLastAdmin_when_deletionRequested() {
    // Given
    UUID adminAId = insertUser("admin-a@example.com", "pw-admin", Role.ADMIN);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When / Then
    assertThatThrownBy(() -> service.request(adminAId, "pw-admin"))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessage("The last administrator cannot delete their account");

    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, adminAId))
        .isNull();
    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_scheduleDeletion_when_requestValid() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When
    DeletionScheduleResponse response = service.request(userAId, "pw-a");

    // Then
    Instant expectedDue = FROZEN.plus(30, ChronoUnit.DAYS);
    assertThat(response.deletionScheduledFor()).isEqualTo(expectedDue);
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isEqualTo(FROZEN);
    verify(emailSender)
        .send(
            "user-a@example.com",
            "Reprise account deletion scheduled",
            "Your Reprise account will be deleted on 2026-10-01. If this wasn't you, sign in and cancel.");
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_keepOriginalDate_when_requestIsRepeated() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);
    service.request(userAId, "pw-a");
    Instant firstDate =
        jdbc.queryForObject(
            "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId);

    // When / Then
    assertThatThrownBy(() -> service.request(userAId, "pw-a"))
        .isInstanceOf(DuplicateResourceException.class)
        .hasMessage("Account deletion is already scheduled");

    Instant secondDate =
        jdbc.queryForObject(
            "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId);
    assertThat(secondDate).isEqualTo(firstDate);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_scheduleDeletion_when_twoAdminsExist() {
    // Given
    UUID adminAId = insertUser("admin-a@example.com", "pw-a", Role.ADMIN);
    UUID adminBId = insertUser("admin-b@example.com", "pw-b", Role.ADMIN);

    // When
    DeletionScheduleResponse response = service.request(adminAId, "pw-a");

    // Then
    Instant expectedDue = FROZEN.plus(30, ChronoUnit.DAYS);
    assertThat(response.deletionScheduledFor()).isEqualTo(expectedDue);
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, adminAId))
        .isEqualTo(FROZEN);
    verify(emailSender)
        .send(
            "admin-a@example.com",
            "Reprise account deletion scheduled",
            "Your Reprise account will be deleted on 2026-10-01. If this wasn't you, sign in and cancel.");
    assertUserBIntact(adminBId, "admin-b@example.com", Role.ADMIN);
  }

  @Test
  void should_throwIncorrectCurrentPassword_when_passwordIsIncorrect() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When / Then
    assertThatThrownBy(() -> service.request(userAId, "wrong-pw"))
        .isInstanceOf(IncorrectCurrentPasswordException.class)
        .hasMessage("Current password is incorrect");

    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNull();
    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_throwUnauthenticated_when_userNotFound() {
    // Given
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);
    UUID nonExistentId = UuidV7.generate();

    // When / Then
    assertThatThrownBy(() -> service.request(nonExistentId, "any-password"))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Authentication is required");

    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_cancelDeletion_when_scheduled() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);
    service.request(userAId, "pw-a");

    // When
    service.cancel(userAId);

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNull();
    verify(emailSender)
        .send(
            "user-a@example.com",
            "Reprise account deletion cancelled",
            "Your Reprise account deletion has been cancelled.");
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_throwNotFound_when_cancellationNotScheduled() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When / Then
    assertThatThrownBy(() -> service.cancel(userAId))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("No account deletion is scheduled");

    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_sendMailOnlyAfterCommit_when_requestCommits() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When
    transactions.executeWithoutResult(
        status -> {
          service.request(userAId, "pw-a");
          verifyNoInteractions(emailSender);
        });

    // Then
    verify(emailSender)
        .send(
            eq("user-a@example.com"),
            eq("Reprise account deletion scheduled"),
            contains("2026-10-01"));
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_sendNothing_when_transactionRollsBack() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);

    // When
    transactions.executeWithoutResult(
        status -> {
          service.request(userAId, "pw-a");
          status.setRollbackOnly();
        });

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNull();
    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_sendCancellationMailOnlyAfterCommit_when_cancelCommits() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);
    service.request(userAId, "pw-a");
    clearInvocations(emailSender);

    // When
    transactions.executeWithoutResult(
        status -> {
          service.cancel(userAId);
          verifyNoInteractions(emailSender);
        });

    // Then
    verify(emailSender)
        .send(
            eq("user-a@example.com"),
            eq("Reprise account deletion cancelled"),
            eq("Your Reprise account deletion has been cancelled."));
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_sendNoCancellationMail_when_cancelTransactionRollsBack() {
    // Given
    UUID userAId = insertUser("user-a@example.com", "pw-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "pw-b", Role.USER);
    service.request(userAId, "pw-a");
    clearInvocations(emailSender);

    // When
    transactions.executeWithoutResult(
        status -> {
          service.cancel(userAId);
          status.setRollbackOnly();
        });

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNotNull();
    verifyNoInteractions(emailSender);
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  private UUID insertUser(String email, String password, Role role) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, role) VALUES (?, ?::citext, ?, ?, ?)",
        id,
        email,
        passwordEncoder.encode(password),
        "User " + email,
        role.name());
    return id;
  }

  private void assertUserBIntact(UUID userBId, String expectedEmail, Role expectedRole) {
    User b = userRepository.findById(userBId).orElseThrow();
    assertThat(b.getEmail()).isEqualTo(expectedEmail);
    assertThat(b.getRole()).isEqualTo(expectedRole);
    assertThat(b.getDeletionRequestedAt()).isNull();
  }
}
