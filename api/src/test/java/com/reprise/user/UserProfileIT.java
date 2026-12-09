package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.StagedWindow;
import com.reprise.user.dto.request.UpdateProfileRequest;
import com.reprise.user.dto.response.UserResponse;

import tools.jackson.databind.ObjectMapper;

/**
 * The profile endpoints end to end against a real PostgreSQL. A changed password is only changed if
 * the old one stops opening the account and the new one starts, and that is a fact about the row
 * and the login path together — no unit test that mocks the encoder can say it.
 *
 * <p>Deliberately not {@code @Transactional}: the assertions read back through HTTP requests of
 * their own, in their own transactions, so the tables are truncated around each test instead.
 *
 * <p>Every login here is stamped with an address of this class's own, and a different one per test:
 * five requests per address per fifteen minutes is the limit and the window outlives the whole
 * suite. See {@link AbstractIntegrationTest#asClient(int)}.
 *
 * <p>The per-account budget that class describes cannot be stamped away, so it is counted here
 * instead, and this class has the least headroom of any in the shared context: it spends <strong>10
 * of the 20</strong> requests {@code profile@example.com} has in a fifteen-minute window. Ten more,
 * and a test here starts failing for a reason that has nothing to do with what it asserts. The
 * password changes are not part of it — they are counted per user id, and every test inserts an
 * account of its own.
 *
 * <p>That ten is measured, not counted off the source, and it is measurable again in one command
 * whenever a login is added anywhere in the shared context: run the integration suite with {@code
 * -Dapp.auth.account-attempts=N} and bisect. It is green at 11, green at 10 and red at 9 as this is
 * written. Re-measuring matters more than the arithmetic because of how it fails: at 9 the red test
 * was {@code should_leaveTheAbsentFieldsAlone_when_oneFieldIsPatched} — a 429 inside an assertion
 * about patching a profile, in whichever test JUnit happened to run last. Loud, and pointing at the
 * wrong thing.
 */
@AutoConfigureMockMvc
class UserProfileIT extends AbstractIntegrationTest {

  private static final String EMAIL = "profile@example.com";
  private static final String OLD_PASSWORD = "the password I had";
  private static final String NEW_PASSWORD = "a whole new password";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private UserService userService;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_returnTheProfileAndNeverTheHash_when_theOwnerAsksForIt() throws Exception {
    // given
    insertUser();
    Session session = logIn(0);

    // when / then: the stored hash is a credential, and the one response that carries this
    // account's fields is the likeliest place for it to escape
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", "Bearer " + session.accessToken()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value(EMAIL))
        .andExpect(jsonPath("$.displayName").value("Profiled"))
        .andExpect(jsonPath("$.role").value("USER"))
        .andExpect(content().string(not(containsString(column("password_hash")))));
  }

  @Test
  void should_leaveTheAbsentFieldsAlone_when_oneFieldIsPatched() throws Exception {
    // given
    insertUser();
    Session session = logIn(1);

    // when
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .header("Authorization", "Bearer " + session.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Renamed\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.displayName").value("Renamed"))
        .andExpect(jsonPath("$.timezone").value("Europe/Istanbul"));

    // then: the change really reached the row, and a field the patch did not name was not
    // blanked on the way — which a service test with a mocked repository cannot show
    assertThat(column("display_name")).isEqualTo("Renamed");
    assertThat(column("timezone")).isEqualTo("Europe/Istanbul");
    assertThat(column("locale")).isEqualTo("en-GB");
  }

  @Test
  void should_letTheOwnerInWithTheNewPasswordOnly_when_theProfileChangesIt() throws Exception {
    // given: an account and a session someone is holding
    insertUser();
    Session session = logIn(2);

    // when
    mockMvc
        .perform(changePassword(session.accessToken(), OLD_PASSWORD, NEW_PASSWORD))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    // then: the old password is over and the new one works — the whole point of the endpoint,
    // and nothing short of logging in twice proves it
    mockMvc.perform(login(OLD_PASSWORD, 2)).andExpect(status().isUnauthorized());
    mockMvc.perform(login(NEW_PASSWORD, 2)).andExpect(status().isOk());
    // and: the session that existed before the change is over too. Changing a password is what
    // somebody does when they think their account is taken; leaving the thief signed in with a
    // thirty-day refresh token would defeat it.
    mockMvc.perform(refresh(session.refreshToken())).andExpect(status().isUnauthorized());
  }

  @Test
  void should_refuseAndKeepEverySession_when_theCurrentPasswordIsWrong() throws Exception {
    // given
    insertUser();
    Session session = logIn(3);

    // when / then: an access token is bearer-only and short-lived but it is still stealable, so
    // it must not be enough on its own to lock the owner out of their own account
    mockMvc
        .perform(changePassword(session.accessToken(), "not my password", NEW_PASSWORD))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));

    // and: nothing was changed by the attempt — neither the password nor the live session
    mockMvc.perform(login(OLD_PASSWORD, 3)).andExpect(status().isOk());
    mockMvc.perform(refresh(session.refreshToken())).andExpect(status().isOk());
  }

  @Test
  void should_keepTheNewPassword_when_aProfilePatchIsInFlightAsThePasswordChanges()
      throws Exception {
    // given: a profile patch that has loaded the account and dirtied one field, not yet
    // committed. Nothing exotic — a rename typed on a laptop while the owner replaces a
    // password on a phone, which is exactly when somebody replaces a password.
    UUID userId = insertUser();
    Session session = logIn(4);

    // when: the password change commits inside that window. The patch's transaction is held
    // open by the test rather than by luck, and open() returns only once the patch has really
    // loaded the account — a patch that never got that far fails as itself rather than letting
    // this degrade into two ordinary sequential writes. Unlike the three lock-wait stagings
    // that share this helper there is no meet() here, and deliberately: the patch holds no row
    // lock while it waits — nothing has been flushed yet — so the change is free to commit
    // ahead of it, and a change that had to queue behind it would be the wrong test.
    try (StagedWindow<Void> patch =
        StagedWindow.open(
            transactions,
            jdbc,
            "the profile patch",
            () -> {
              userService.updateProfile(
                  userId, new UpdateProfileRequest("Renamed", null, null, null));
              return null;
            })) {
      mockMvc
          .perform(changePassword(session.accessToken(), OLD_PASSWORD, NEW_PASSWORD))
          .andExpect(status().isNoContent());
      patch.release();

      // then: the retired password stays retired. Without @DynamicUpdate on User this patch
      // emits a static UPDATE carrying every mapped column — including the password_hash it
      // loaded and never touched — so it writes the old credential back over the new one and
      // revives a password its owner has just replaced. The sessions stay swept, which makes it
      // worse rather than better: nothing looks wrong until the old password opens the account.
      mockMvc.perform(login(OLD_PASSWORD, 4)).andExpect(status().isUnauthorized());
      mockMvc.perform(login(NEW_PASSWORD, 4)).andExpect(status().isOk());
      // and: the patch itself still landed, so this is not fixed by dropping the write
      assertThat(column("display_name")).isEqualTo("Renamed");
    }
  }

  @Test
  void should_return401_when_nobodyIsAuthenticated() throws Exception {
    // given / when / then: the profile is the caller's own, so there is no anonymous reading of
    // it — the endpoint is not in the five public auth paths and must not become public by
    // accident
    mockMvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized());
  }

  @Test
  void should_showScheduledDate_when_profileHasPendingDeletion() throws Exception {
    // Given A requested deletion at a fixed instant, B did not.
    UUID userA = insertUser("pending@example.com");
    UUID userB = insertUser("active@example.com");
    Instant requestedAt = Instant.parse("2026-09-27T10:00:00Z");
    jdbc.update(
        "UPDATE users SET deletion_requested_at = ? WHERE id = ?",
        Timestamp.from(requestedAt),
        userA);
    Session sessionA = logIn("pending@example.com", 5);
    Session sessionB = logIn("active@example.com", 6);

    // When
    String bodyA =
        mockMvc
            .perform(
                get("/api/v1/users/me").header("Authorization", "Bearer " + sessionA.accessToken()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UserResponse profileA = objectMapper.readValue(bodyA, UserResponse.class);

    String bodyB =
        mockMvc
            .perform(
                get("/api/v1/users/me").header("Authorization", "Bearer " + sessionB.accessToken()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UserResponse profileB = objectMapper.readValue(bodyB, UserResponse.class);

    // Then
    assertThat(bodyA).contains("\"deletionScheduledFor\":\"2026-10-27T10:00:00Z\"");
    assertThat(bodyB).doesNotContain("deletionScheduledFor");
    assertThat(profileA.deletionScheduledFor()).isEqualTo(Instant.parse("2026-10-27T10:00:00Z"));
    assertThat(profileB.deletionScheduledFor()).isNull();
  }

  /** The access and refresh tokens a real login hands back. */
  private record Session(String accessToken, String refreshToken) {}

  private Session logIn(String email, int caller) throws Exception {
    String body =
        mockMvc
            .perform(login(email, OLD_PASSWORD, caller))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var json = objectMapper.readTree(body);
    return new Session(json.get("accessToken").asText(), json.get("refreshToken").asText());
  }

  private Session logIn(int caller) throws Exception {
    return logIn(EMAIL, caller);
  }

  private MockHttpServletRequestBuilder login(String email, String password, int caller) {
    return post("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder login(String password, int caller) {
    return login(EMAIL, password, caller);
  }

  private MockHttpServletRequestBuilder refresh(String refreshToken) {
    return post("/api/v1/auth/refresh")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"refreshToken\":\"" + refreshToken + "\"}");
  }

  private MockHttpServletRequestBuilder changePassword(
      String accessToken, String current, String replacement) {
    return put("/api/v1/users/me/password")
        .header("Authorization", "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + replacement + "\"}");
  }

  private String column(String name) {
    return jdbc.queryForObject("SELECT " + name + " FROM users", String.class);
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        passwordEncoder.encode(OLD_PASSWORD),
        "Profiled");
    return id;
  }

  private UUID insertUser() {
    return insertUser(EMAIL);
  }
}
