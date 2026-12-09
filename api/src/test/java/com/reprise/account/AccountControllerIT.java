package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.notification.EmailSender;
import com.reprise.security.JwtService;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

/**
 * End-to-end integration tests for account deletion endpoints against PostgreSQL.
 *
 * <p>Verifies authentication, shared per-user password rate limiting, transactional scheduling and
 * cancellation, and user isolation.
 */
@AutoConfigureMockMvc
class AccountControllerIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JwtService jwtService;
  @Autowired private UserRepository userRepository;

  @MockitoBean private EmailSender emailSender;

  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_rateLimitSixthAttempt_when_passwordChecksShareTheUserBucket() throws Exception {
    // Given: two users A and B with real passwords
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);
    String bToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userBId, "user-b@example.com", Role.USER);

    // Five authenticated password checks already spent A's budget
    for (int i = 0; i < 5; i++) {
      postDeletion(aToken, "wrong")
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));
    }

    // When A tries a sixth time, bcrypt is not entered
    postDeletion(aToken, "wrong").andExpect(status().isTooManyRequests());

    // Then B's budget is unaffected
    postDeletion(bToken, "wrong")
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));

    // And B's account is intact
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_notSpendPasswordLimiter_when_deleteIsCalled() throws Exception {
    // Given: two users A and B
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    // Spend 4 of A's 5 password attempts
    for (int i = 0; i < 4; i++) {
      postDeletion(aToken, "wrong").andExpect(status().isForbidden());
    }

    // When: A calls DELETE (which returns 404 because no deletion is scheduled)
    deleteDeletion(aToken).andExpect(status().isNotFound());

    // Then: A still has the 5th password attempt available (returns 403, not 429)
    postDeletion(aToken, "wrong")
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));

    // And only the sixth POST attempt is rate-limited
    postDeletion(aToken, "wrong").andExpect(status().isTooManyRequests());

    // And B's account is intact
    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_scheduleDeletion_when_validPasswordProvided() throws Exception {
    // Given
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    // When
    postDeletion(aToken, "real-password-a")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.deletionScheduledFor").isNotEmpty());

    // Then
    Instant scheduledAt =
        jdbc.queryForObject(
            "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId);
    assertThat(scheduledAt).isNotNull();

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_cancelScheduledDeletion_when_deleteInvoked() throws Exception {
    // Given
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    postDeletion(aToken, "real-password-a").andExpect(status().isOk());
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNotNull();

    // When
    deleteDeletion(aToken).andExpect(status().isNoContent());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId))
        .isNull();

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_return409WithoutChangingDate_when_requestIsRepeated() throws Exception {
    // Given
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    postDeletion(aToken, "real-password-a").andExpect(status().isOk());
    Instant firstDate =
        jdbc.queryForObject(
            "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId);

    // When / Then
    postDeletion(aToken, "real-password-a")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

    Instant secondDate =
        jdbc.queryForObject(
            "SELECT deletion_requested_at FROM users WHERE id = ?", Instant.class, userAId);
    assertThat(secondDate).isEqualTo(firstDate);

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_return404_when_cancelCalledWithNoScheduledDeletion() throws Exception {
    // Given
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    // When / Then
    deleteDeletion(aToken)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_return400_when_passwordIsBlankOrEmpty() throws Exception {
    // Given
    UUID userAId = insertUser("user-a@example.com", "real-password-a", Role.USER);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String aToken =
        AccessTokens.forStoredUser(jdbc, jwtService, userAId, "user-a@example.com", Role.USER);

    // When / Then
    postDeletion(aToken, "")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("currentPassword")));

    postDeletion(aToken, "   ")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("currentPassword")));

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_return401_when_unauthenticated() throws Exception {
    // Given
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"any-password\"}"))
        .andExpect(status().isUnauthorized());

    mockMvc.perform(delete("/api/v1/account/deletion")).andExpect(status().isUnauthorized());

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  @Test
  void should_return422_when_lastAdminRequestsDeletion() throws Exception {
    // Given
    UUID adminAId = insertUser("admin-a@example.com", "admin-pw", Role.ADMIN);
    UUID userBId = insertUser("user-b@example.com", "real-password-b", Role.USER);
    String adminToken =
        AccessTokens.forStoredUser(jdbc, jwtService, adminAId, "admin-a@example.com", Role.ADMIN);

    // When / Then
    postDeletion(adminToken, "admin-pw")
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));

    assertUserBIntact(userBId, "user-b@example.com", Role.USER);
  }

  private ResultActions postDeletion(String token, String password) throws Exception {
    return mockMvc.perform(
        post("/api/v1/account/deletion")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"" + password + "\"}"));
  }

  private ResultActions deleteDeletion(String token) throws Exception {
    return mockMvc.perform(
        delete("/api/v1/account/deletion").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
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
