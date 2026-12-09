package com.reprise.apitoken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.fixture.AccessTokens;
import com.reprise.notification.EmailSender;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class ApiTokenLifecycleIT extends AbstractIntegrationTest {
  private static final String PASSWORD = "a strong password";
  private static final String NEW_PASSWORD = "a stronger password";

  @Autowired private DataSource dataSource;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private MockMvc mvc;
  @Autowired private JwtService jwtService;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private ObjectMapper json;
  @Autowired private Clock clock;
  @Autowired private ApiTokenService tokens;
  @Autowired private TransactionTemplate transactions;
  @MockitoBean private EmailSender emailSender;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_revokeTokensAndKeepThemRevoked_when_deletionIsCancelled() throws Exception {
    UUID owner = insertUser();
    String jwt = jwt(owner);
    JsonNode token = createThroughHttp(jwt);
    String raw = token.get("token").asText();
    UUID id = UUID.fromString(token.get("id").asText());
    assertUsable(raw);

    requestDeletion(jwt);

    assertThat(
            jdbc.queryForObject(
                "SELECT revoked_at FROM api_tokens WHERE id = ?", Timestamp.class, id))
        .isNotNull();
    assertRejected(raw);
    mvc.perform(delete("/api/v1/account/deletion").header("Authorization", bearer(jwt)))
        .andExpect(status().isNoContent());
    assertRejected(raw);
    mvc.perform(get("/api/v1/api-tokens").header("Authorization", bearer(jwt)))
        .andExpect(status().isOk());
    requestDeletion(jwt);
    mvc.perform(
            post("/api/v1/api-tokens")
                .header("Authorization", bearer(jwt))
                .contentType(MediaType.APPLICATION_JSON)
                .content(tokenBody("Pending")))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void should_revokeAfterRecoveryButKeepTokensAfterVoluntaryChange() throws Exception {
    UUID owner = insertUser();
    String jwt = jwt(owner);
    String recoveredToken = createThroughHttp(jwt).get("token").asText();
    String reset = "reset-" + UUID.randomUUID();
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        owner,
        TokenHasher.sha256Hex(reset),
        Timestamp.from(clock.instant().plus(Duration.ofMinutes(30))));

    mvc.perform(
            post("/api/v1/auth/password/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + reset + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
        .andExpect(status().isNoContent());
    assertRejected(recoveredToken);

    String freshJwt = jwt(owner);
    String voluntaryToken = createThroughHttp(freshJwt).get("token").asText();
    mvc.perform(
            put("/api/v1/users/me/password")
                .header("Authorization", bearer(freshJwt))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\""
                        + NEW_PASSWORD
                        + "\",\"newPassword\":\"another strong password\"}"))
        .andExpect(status().isNoContent());
    assertUsable(voluntaryToken);
  }

  @Test
  void should_refuseCreation_when_passwordRecoveryCommitsWhileCreateWaitsForTheUserLock()
      throws Exception {
    // given
    UUID owner = insertUser();
    String jwt = jwt(owner);
    String reset = "reset-" + UUID.randomUUID();
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        owner,
        TokenHasher.sha256Hex(reset),
        Timestamp.from(clock.instant().plus(Duration.ofMinutes(30))));
    CountDownLatch locked = new CountDownLatch(1);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      // when: the reset owns the row before the create request passes JWT verification.
      Future<Integer> creation =
          pool.submit(
              () -> {
                if (!locked.await(10, TimeUnit.SECONDS)) {
                  throw new AssertionError("User row was not locked");
                }
                return mvc.perform(
                        post("/api/v1/api-tokens")
                            .header("Authorization", bearer(jwt))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(tokenBody("Racing")))
                    .andReturn()
                    .getResponse()
                    .getStatus();
              });
      transactions.executeWithoutResult(
          status -> {
            jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, owner);
            locked.countDown();
            awaitCreateLockWait(creation);
            try {
              mvc.perform(
                      post("/api/v1/auth/password/reset")
                          .contentType(MediaType.APPLICATION_JSON)
                          .content(
                              "{\"token\":\""
                                  + reset
                                  + "\",\"newPassword\":\""
                                  + NEW_PASSWORD
                                  + "\"}"))
                  .andExpect(status().isNoContent());
            } catch (Exception e) {
              throw new RuntimeException(e);
            }
          });
      // then
      assertThat(creation.get(20, TimeUnit.SECONDS)).isEqualTo(401);
      assertThat(liveCount(owner)).isZero();
    } finally {
      pool.shutdownNow();
      pool.awaitTermination(5, TimeUnit.SECONDS);
    }
  }

  /**
   * Polls {@code pg_stat_activity} until another backend is waiting on a lock in a statement that
   * touches {@code users}. The poll uses its own autocommit connection, never the caller's: the
   * caller holds the row lock inside a transaction, and PostgreSQL caches the activity snapshot for
   * the length of a transaction, so a poll made inside it would keep reading the first snapshot and
   * never see the waiter.
   */
  private void awaitCreateLockWait(Future<?> creation) {
    Instant deadline = clock.instant().plusSeconds(10);
    try (Connection probe = dataSource.getConnection();
        PreparedStatement statement =
            probe.prepareStatement(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                    + " AND datname = current_database() AND query ILIKE '%users%'"
                    + " AND pid <> pg_backend_pid()")) {
      while (clock.instant().isBefore(deadline)) {
        try (ResultSet rows = statement.executeQuery()) {
          rows.next();
          if (rows.getInt(1) > 0) {
            return;
          }
        }
        if (creation.isDone()) {
          throw new AssertionError("Create completed before waiting for the user lock");
        }
        Thread.sleep(10);
      }
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
    throw new AssertionError("Create did not wait for the user lock within 10 seconds");
  }

  @Test
  void should_leaveNoLiveToken_when_createAndDeletionRace() throws Exception {
    // given
    UUID owner = insertUser();
    String jwt = jwt(owner);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      // when
      Future<Throwable> creation =
          pool.submit(
              () ->
                  runTogether(
                      ready,
                      go,
                      () ->
                          transactions.executeWithoutResult(
                              status ->
                                  tokens.create(
                                      owner,
                                      stamp(owner),
                                      "Racing",
                                      Set.of(ApiScope.EXERCISES_READ),
                                      30))));
      Future<Throwable> deletion =
          pool.submit(
              () ->
                  runTogether(
                      ready,
                      go,
                      () ->
                          transactions.executeWithoutResult(
                              status -> {
                                try {
                                  requestDeletion(jwt);
                                } catch (Exception e) {
                                  throw new RuntimeException(e);
                                }
                              })));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      go.countDown();
      Throwable createError = creation.get(20, TimeUnit.SECONDS);
      // then
      assertThat(createError == null || createError instanceof BusinessRuleException).isTrue();
      assertThat(deletion.get(20, TimeUnit.SECONDS)).isNull();
    } finally {
      // close() would wait forever on a lock-blocked task
      pool.shutdownNow();
      pool.awaitTermination(5, TimeUnit.SECONDS);
    }
    assertThat(liveCount(owner)).isZero();
  }

  @Test
  void should_allowOnlyOneCreate_when_nineLiveTokensRaceForLastSlot() throws Exception {
    // given
    UUID owner = insertUser();
    for (int i = 0; i < 9; i++) {
      tokens.create(owner, stamp(owner), "Existing " + i, Set.of(ApiScope.EXERCISES_READ), 30);
    }
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      // when
      Future<Throwable> first =
          pool.submit(
              () ->
                  runTogether(
                      ready,
                      go,
                      () ->
                          transactions.executeWithoutResult(
                              status ->
                                  tokens.create(
                                      owner,
                                      stamp(owner),
                                      "First",
                                      Set.of(ApiScope.EXERCISES_READ),
                                      30))));
      Future<Throwable> second =
          pool.submit(
              () ->
                  runTogether(
                      ready,
                      go,
                      () ->
                          transactions.executeWithoutResult(
                              status ->
                                  tokens.create(
                                      owner,
                                      stamp(owner),
                                      "Second",
                                      Set.of(ApiScope.EXERCISES_READ),
                                      30))));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      go.countDown();
      Throwable a = first.get(20, TimeUnit.SECONDS);
      Throwable b = second.get(20, TimeUnit.SECONDS);
      // then
      assertThat(
              (a == null && b instanceof BusinessRuleException)
                  || (b == null && a instanceof BusinessRuleException))
          .isTrue();
    } finally {
      // close() would wait forever on a lock-blocked task
      pool.shutdownNow();
      pool.awaitTermination(5, TimeUnit.SECONDS);
    }
    assertThat(liveCount(owner)).isEqualTo(10);
  }

  private Throwable runTogether(CountDownLatch ready, CountDownLatch go, Runnable action) {
    ready.countDown();
    try {
      if (!go.await(10, TimeUnit.SECONDS)) {
        return new AssertionError("Concurrent operation did not start");
      }
      action.run();
      return null;
    } catch (Throwable error) {
      return error;
    }
  }

  private long stamp(UUID owner) {
    return JwtService.epochMicros(
        jdbc.queryForObject(
                "SELECT credentials_changed_at FROM users WHERE id = ?", Timestamp.class, owner)
            .toInstant());
  }

  private int liveCount(UUID owner) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM api_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ?",
        Integer.class,
        owner,
        Timestamp.from(clock.instant()));
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("token-lifecycle"),
        passwordEncoder.encode(PASSWORD),
        "Token Lifecycle");
    return id;
  }

  private String jwt(UUID owner) {
    String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, owner);
    return AccessTokens.forStoredUser(jdbc, jwtService, owner, email, Role.USER);
  }

  private JsonNode createThroughHttp(String jwt) throws Exception {
    String body =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", bearer(jwt))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(tokenBody("Assistant")))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return json.readTree(body);
  }

  private void requestDeletion(String jwt) throws Exception {
    mvc.perform(
            post("/api/v1/account/deletion")
                .header("Authorization", bearer(jwt))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + PASSWORD + "\"}"))
        .andExpect(status().isOk());
  }

  private void assertUsable(String raw) throws Exception {
    mvc.perform(get("/api/v1/exercises").header("Authorization", bearer(raw)))
        .andExpect(status().isOk());
  }

  private void assertRejected(String raw) throws Exception {
    mvc.perform(get("/api/v1/exercises").header("Authorization", bearer(raw)))
        .andExpect(status().isUnauthorized());
  }

  private static String tokenBody(String name) {
    return "{\"name\":\"" + name + "\",\"scopes\":[\"exercises:read\"]}";
  }

  private static String bearer(String raw) {
    return "Bearer " + raw;
  }
}
