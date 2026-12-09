package com.reprise.sync;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * {@code GET /sync/status} end to end, and with it the eight aggregate queries behind it — {@code
 * findLatestChange} and {@code findOldestTombstone} on {@code WorkoutSessionRepository}, {@code
 * RoutineRepository}, {@code ExerciseSyncFeedRepository} and {@code PlaceRepository}.
 *
 * <p><b>None of that JPQL had ever executed.</b> Each of the four handlers has a unit test that
 * stubs its repository and asserts the handler passes the answer through, and {@code
 * SyncServiceTest} mocks all four handlers to pin the max/min aggregation — so the queries were
 * verified everywhere except against a database. A mistyped ownership column, a visibility
 * predicate that hid the catalogue, or a tombstone filter that disagreed with the pull query would
 * have passed every one of those tests. This class is the layer that runs them.
 *
 * <p><b>This class itself does not exercise {@code places}</b> — no fixture here inserts a place
 * row, so the two {@code PlaceRepository} queries this endpoint aggregates
 * (`findLatestChange`/`findOldestTombstone`) are reached here only through the empty-user case
 * every other type already covers, not through a two-owner fixture of their own. {@code
 * PlaceSyncHandlerIT} proves the owner-scoping predicate on {@code PlaceRepository}'s pull query
 * (`findChangedForOwner`) against two real owners, but that is a different query from these two —
 * the ownership predicate on {@code findLatestChange}/{@code findOldestTombstone} has no dedicated
 * two-owner guard of its own today.
 *
 * <p>Three claims are checked per field, because they are the three ways an aggregate over a
 * user-scoped table goes wrong: the caller's own rows count, another user's never do, and a
 * catalogue exercise — {@code owner_id IS NULL} — counts for everyone. Tombstones are included in
 * {@code latestChangeAt} for the reason the port's javadoc gives: a deletion is still a change the
 * client must fetch, so a feed whose only recent event was a delete must not report that there is
 * nothing to pull.
 *
 * <p><b>{@code TRUNCATE users CASCADE} before and after each test</b>, as {@code RoutineApiIT}
 * does. One container serves the suite; several classes state that their rows outlive them; and a
 * catalogue exercise is visible to <em>every</em> user, so the "no rows at all" case below is only
 * a fact about a user when it is also a fact about the table. {@code TRUNCATE users CASCADE}
 * reaches {@code exercises} through {@code fk_exercises_owner} and empties it wholesale, catalogue
 * rows included, which is what makes that test deterministic rather than dependent on which classes
 * ran first.
 *
 * <p>Timestamps here are far-dated on purpose — the assertions are equalities against a {@code MAX}
 * and a {@code MIN}, and a fixture that used "about now" would be indistinguishable from a row some
 * other class left behind.
 */
@AutoConfigureMockMvc
class SyncStatusIT extends AbstractIntegrationTest {

  private static final String STATUS = "/api/v1/sync/status";

  private static final Instant SESSION_CHANGED = Instant.parse("2030-01-01T00:00:00Z");
  private static final Instant ROUTINE_CHANGED = Instant.parse("2030-02-01T00:00:00Z");
  private static final Instant EXERCISE_CHANGED = Instant.parse("2030-03-01T00:00:00Z");
  private static final Instant STRANGER_CHANGED = Instant.parse("2040-01-01T00:00:00Z");

  private static final Instant SESSION_DELETED = Instant.parse("2020-01-01T00:00:00Z");
  private static final Instant ROUTINE_DELETED = Instant.parse("2019-01-01T00:00:00Z");
  private static final Instant EXERCISE_DELETED = Instant.parse("2018-01-01T00:00:00Z");
  private static final Instant STRANGER_DELETED = Instant.parse("2000-01-01T00:00:00Z");

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;

  private UUID user;
  private String userEmail;
  private UUID stranger;

  @BeforeEach
  void emptyTheSystemAndAdmitTwoUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userEmail = uniqueEmail("sync-status");
    user = insertUser(userEmail);
    stranger = insertUser(uniqueEmail("sync-status-stranger"));
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_reportNeitherAChangeNorAHorizon_when_theUserHasNoRowsAndNothingIsVisible()
      throws Exception {
    // given: an account with no sessions, no routines, no custom exercises, and — because the
    // table was truncated — no catalogue rows to be visible to it either

    // when / then: both aggregates come back absent rather than as an epoch standing in for
    // "never", which is the null path the three MAX/MIN queries take when nothing matches
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverTime").exists())
        .andExpect(jsonPath("$.latestChangeAt").doesNotExist())
        .andExpect(jsonPath("$.tombstoneHorizon").doesNotExist());
  }

  @Test
  void should_reportTheNewestOfTheCallersOwnRows_when_severalTypesHaveChanged() throws Exception {
    // given: a session and a routine of the caller's own, the routine changed later
    insertSession(user, SESSION_CHANGED, null);
    insertRoutine(user, ROUTINE_CHANGED, null);

    // when / then: the maximum across types, because a client must pull again if any type moved
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latestChangeAt").value(ROUTINE_CHANGED.toString()))
        .andExpect(jsonPath("$.tombstoneHorizon").doesNotExist());
  }

  @Test
  void should_ignoreAnotherUsersRows_when_reportingTheNewestChange() throws Exception {
    // given: the caller's own session, and a stranger's session, routine and custom exercise all
    // changed a decade later
    insertSession(user, SESSION_CHANGED, null);
    insertSession(stranger, STRANGER_CHANGED, null);
    insertRoutine(stranger, STRANGER_CHANGED, null);
    insertExercise(stranger, STRANGER_CHANGED, null);

    // when / then: the caller's own row is the answer — a status that leaked the stranger's would
    // send this client pulling for changes it can never be shown
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latestChangeAt").value(SESSION_CHANGED.toString()));
  }

  @Test
  void should_countACatalogueExercise_when_reportingTheNewestChangeForEveryUser() throws Exception {
    // given: a catalogue row, which has no owner at all, and one custom exercise each
    insertExercise(null, EXERCISE_CHANGED, null);
    insertExercise(user, SESSION_CHANGED, null);
    insertExercise(stranger, SESSION_CHANGED, null);

    // when / then: the catalogue row is the newest thing visible to the caller — the weekly import
    // edits rows nobody owns, and every device still has to fetch them
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latestChangeAt").value(EXERCISE_CHANGED.toString()));

    // and: the same answer for a second account, because visibility is not ownership
    mockMvc
        .perform(get(STATUS).header("Authorization", bearerFor(stranger)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latestChangeAt").value(EXERCISE_CHANGED.toString()));
  }

  @Test
  void should_countATombstone_when_theOnlyRecentEventWasADelete() throws Exception {
    // given: one session, deleted — and nothing else
    insertSession(user, SESSION_CHANGED, SESSION_DELETED);

    // when / then: still a change to pull. The row set here is exactly the one the pull query
    // walks, tombstones included, so a status that filtered them would tell a client there is
    // nothing to fetch while a deletion waits in the feed.
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.latestChangeAt").value(SESSION_CHANGED.toString()))
        .andExpect(jsonPath("$.tombstoneHorizon").value(SESSION_DELETED.toString()));
  }

  @Test
  void should_reportTheOldestVisibleTombstone_when_severalTypesCarryOne() throws Exception {
    // given: a tombstone of each type visible to the caller, the catalogue one the oldest, and a
    // stranger's older still
    insertSession(user, SESSION_CHANGED, SESSION_DELETED);
    insertRoutine(user, ROUTINE_CHANGED, ROUTINE_DELETED);
    insertExercise(null, EXERCISE_CHANGED, EXERCISE_DELETED);
    insertSession(stranger, STRANGER_CHANGED, STRANGER_DELETED);

    // when / then: the minimum across the types the caller can see, and nothing beyond it — the
    // horizon is what tells a client whether its cursor is still usable, and a stranger's older
    // tombstone would push that answer back for no reason
    mockMvc
        .perform(get(STATUS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tombstoneHorizon").value(EXERCISE_DELETED.toString()));
  }

  // ===================================================================================
  // Fixtures
  // ===================================================================================

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, user, userEmail, Role.USER);
  }

  private String bearerFor(UUID otherUser) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, otherUser);
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, otherUser, email, Role.USER);
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Sync Status Probe");
    return id;
  }

  private void insertSession(UUID userId, Instant updatedAt, Instant deletedAt) {
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, updated_at, "
            + "deleted_at) VALUES (?, ?, ?, 'DRAFT', 0, ?, ?)",
        UuidV7.generate(),
        userId,
        LocalDate.of(2026, 8, 21),
        Timestamp.from(updatedAt),
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }

  private void insertRoutine(UUID ownerId, Instant updatedAt, Instant deletedAt) {
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version, updated_at, deleted_at) "
            + "VALUES (?, ?, ?, 0, ?, ?)",
        UuidV7.generate(),
        ownerId,
        "Push Day",
        Timestamp.from(updatedAt),
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }

  /** {@code ownerId} null makes a global catalogue row; non-null makes it that user's own. */
  private void insertExercise(UUID ownerId, Instant updatedAt, Instant deletedAt) {
    UUID id = UuidV7.generate();
    String name = "Exercise " + id;
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, version, updated_at, "
            + "deleted_at) VALUES (?, ?, ?, ?, ?, 0, ?, ?)",
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        Timestamp.from(updatedAt),
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }
}
