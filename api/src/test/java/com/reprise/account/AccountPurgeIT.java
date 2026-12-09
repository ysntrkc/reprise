package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.CredentialsChangedAtReader;
import com.reprise.user.Role;
import com.reprise.user.UserRepository;

@AutoConfigureMockMvc
class AccountPurgeIT extends AbstractIntegrationTest {

  private static final LocalDate PAST = LocalDate.of(2026, 9, 1);
  private static final Set<ForeignKey> EXPECTED_USER_FKS =
      Set.of(
          new ForeignKey("refresh_tokens", "user_id"),
          new ForeignKey("password_reset_tokens", "user_id"),
          new ForeignKey("invites", "created_by"),
          new ForeignKey("invites", "accepted_by"),
          new ForeignKey("api_tokens", "user_id"),
          new ForeignKey("oauth_grants", "user_id"),
          new ForeignKey("exercises", "owner_id"),
          new ForeignKey("routines", "owner_id"),
          new ForeignKey("routine_shares", "shared_by_user_id"),
          new ForeignKey("routine_shares", "shared_with_user_id"),
          new ForeignKey("workout_sessions", "user_id"),
          new ForeignKey("body_measurements", "user_id"),
          new ForeignKey("symptom_entries", "user_id"),
          new ForeignKey("symptom_issues", "user_id"),
          new ForeignKey("places", "owner_id"),
          new ForeignKey("push_subscriptions", "user_id"),
          new ForeignKey("reminders", "user_id"));

  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Autowired private Clock clock;
  @Autowired private UserRepository users;
  @Autowired private AccountPurgeService purgeService;
  @Autowired private CredentialsChangedAtReader credentials;
  @Autowired private JwtService jwt;
  @Autowired private MockMvc mockMvc;

  @Test
  void should_detectEveryUserForeignKey_when_schemaGainsATable() {
    // Given
    Set<ForeignKey> actual = userForeignKeys();

    // When / Then
    assertThat(actual).containsExactlyInAnyOrderElementsOf(EXPECTED_USER_FKS);
    assertThat(jdbc.queryForObject("SELECT to_regclass('data_export_requests')", String.class))
        .isNull();
  }

  @Test
  void should_removeEveryOwnedRowAndTombstone_when_dueUserIsPurged() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    Tree aTree = seedTree(a, true);
    Tree bTree = seedTree(b, false);
    UUID catalogue = UuidV7.generate();
    insertExercise(catalogue, null, null);
    Instant cutoff = cutoff();
    schedule(a, cutoff);
    Map<ForeignKey, Integer> beforeB =
        userForeignKeys().stream()
            .collect(Collectors.toMap(Function.identity(), fk -> countByColumn(fk, b)));

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then
    assertThat(userForeignKeys()).containsExactlyInAnyOrderElementsOf(EXPECTED_USER_FKS);
    for (ForeignKey fk : userForeignKeys()) {
      assertThat(countByColumn(fk, a)).as(fk.toString()).isZero();
      assertThat(countByColumn(fk, b)).as(fk.toString()).isEqualTo(beforeB.get(fk));
    }
    assertThat(count("users", "id", a)).isZero();
    assertThat(count("users", "id", b)).isOne();
    assertThat(oauthRows(a)).isZero();
    assertThat(oauthRows(b)).isEqualTo(4);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth_tokens", Integer.class))
        .isEqualTo(2);
    assertChildrenGone(aTree);
    assertChildrenRemain(bTree);
    assertThat(count("exercises", "id", catalogue)).isOne();
  }

  @Test
  void should_keepOtherUsersRows_when_crossUserReferencesExist() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    Tree aTree = seedTree(a, false);
    Tree bTree = seedTree(b, false);
    jdbc.update(
        "UPDATE routines SET origin_routine_id = ? WHERE id = ?", aTree.routine(), bTree.routine());
    insertShare(aTree.routine(), a, b);
    insertShare(bTree.routine(), b, a);
    insertInvite(a, b);
    insertInvite(b, a);
    Instant cutoff = cutoff();
    schedule(a, cutoff);

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then
    assertThat(count("users", "id", b)).isOne();
    assertChildrenRemain(bTree);
    assertThat(count("routine_shares", "shared_with_user_id", a)).isZero();
    assertThat(count("routine_shares", "shared_by_user_id", a)).isZero();
    assertThat(count("invites", "created_by", a)).isZero();
    assertThat(count("invites", "accepted_by", a)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT origin_routine_id FROM routines WHERE id = ?", UUID.class, bTree.routine()))
        .isNull();
  }

  @Test
  void should_purgeLinkAndAcceptance_when_sharerIsPurged() {
    // Given: the acceptance references the reusable link through its restrictive self-FK.
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    UUID source = fixture.routine(a, "Shared routine");
    UUID copy = fixture.routine(b, "Accepted copy");
    UUID link = insertReusableLinkAndAcceptance(source, a, b);
    assertThat(count("routine_shares", "link_share_id", link)).isOne();
    Instant cutoff = cutoff();
    schedule(a, cutoff);

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then
    for (ForeignKey fk : userForeignKeys()) {
      assertThat(countByColumn(fk, a)).as(fk.toString()).isZero();
    }
    assertThat(count("users", "id", a)).isZero();
    assertThat(count("routine_shares", "id", link)).isZero();
    assertThat(count("routine_shares", "link_share_id", link)).isZero();
    assertThat(count("routines", "id", source)).isZero();
    assertThat(count("users", "id", b)).isOne();
    assertThat(jdbc.queryForObject("SELECT owner_id FROM routines WHERE id = ?", UUID.class, copy))
        .isEqualTo(b);
  }

  @Test
  void should_purgeAcceptance_when_acceptorIsPurged() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    UUID source = fixture.routine(a, "Shared routine");
    UUID copy = fixture.routine(b, "Accepted copy");
    UUID link = insertReusableLinkAndAcceptance(source, a, b);
    assertThat(count("routine_shares", "link_share_id", link)).isOne();
    Instant cutoff = cutoff();
    schedule(b, cutoff);

    // When
    purgeService.purgeDueUser(b, cutoff);

    // Then
    assertThat(count("users", "id", b)).isZero();
    assertThat(count("routine_shares", "shared_with_user_id", b)).isZero();
    assertThat(count("routine_shares", "link_share_id", link)).isZero();
    assertThat(count("routines", "id", copy)).isZero();
    assertThat(count("users", "id", a)).isOne();
    assertThat(count("routines", "id", source)).isOne();
    Map<String, Object> remaining =
        jdbc.queryForMap("SELECT * FROM routine_shares WHERE id = ?", link);
    assertThat(remaining.get("shared_by_user_id")).isEqualTo(a);
    assertThat(remaining.get("shared_with_user_id")).isNull();
    assertThat(remaining.get("status")).isEqualTo("PENDING");
    assertThat(remaining.get("reusable")).isEqualTo(true);
  }

  @Test
  @Transactional
  void should_keepTheLastAdmin_when_eligibilityChangedAfterRequest() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    jdbc.update("UPDATE users SET role = 'USER' WHERE role = 'ADMIN' AND id <> ?", a);
    jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", a);
    Instant cutoff = cutoff();
    schedule(a, cutoff);

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then
    assertThat(count("users", "id", a)).isOne();
    assertThat(count("users", "id", b)).isOne();
    assertThat(users.findById(a).orElseThrow().getDeletionRequestedAt()).isNotNull();
  }

  @Test
  void should_keepUser_when_oneSecondShortOfThirtyDays() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    Instant cutoff = cutoff();
    schedule(a, cutoff.plusSeconds(1));
    schedule(b, cutoff);
    assertThat(users.findDueIds(cutoff)).contains(b).doesNotContain(a);

    // When
    purgeService.purgeDueUser(a, cutoff);
    purgeService.purgeDueUser(b, cutoff);

    // Then
    assertThat(users.findDueIds(cutoff)).doesNotContain(a, b);
    assertThat(count("users", "id", a)).isOne();
    assertThat(count("users", "id", b)).isZero();
  }

  @Test
  void should_finish_when_retriedAfterPriorPurge() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    Instant cutoff = cutoff();
    schedule(a, cutoff);

    // When
    purgeService.purgeDueUser(a, cutoff);
    purgeService.purgeDueUser(a, cutoff);
    purgeService.purgeDueUser(a, cutoff);

    // Then
    assertThat(count("users", "id", a)).isZero();
    assertThat(count("users", "id", b)).isOne();
  }

  @Test
  void should_keepUser_when_deletionWasCancelledBeforePurge() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    Instant cutoff = cutoff();
    schedule(a, cutoff);
    schedule(a, null);

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then
    assertThat(count("users", "id", a)).isOne();
    assertThat(count("users", "id", b)).isOne();
  }

  @Test
  void should_rejectOldAccessToken_when_purgedUserWasCached() throws Exception {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email::text FROM users WHERE id = ?", String.class, a);
    String token = AccessTokens.forStoredUser(jdbc, jwt, a, email, Role.USER);
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    assertThat(credentials.forUser(a)).isPresent();
    Instant cutoff = cutoff();
    schedule(a, cutoff);

    // When
    purgeService.purgeDueUser(a, cutoff);

    // Then: the empty cache read proves filter-level refusal, even though UserService also uses
    // 401.
    assertThat(credentials.forUser(a)).isEmpty();
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isUnauthorized());
    assertThat(count("users", "id", b)).isOne();
  }

  private Set<ForeignKey> userForeignKeys() {
    return Set.copyOf(
        jdbc.query(
            """
        SELECT t.relname, a.attname
        FROM pg_constraint c
        JOIN pg_class t ON t.oid = c.conrelid
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
        WHERE c.contype = 'f' AND c.confrelid = 'users'::regclass
          AND array_length(c.conkey, 1) = 1
          AND c.confkey[1] = (SELECT attnum FROM pg_attribute
                              WHERE attrelid = 'users'::regclass AND attname = 'id')
        """,
            (rs, row) -> new ForeignKey(rs.getString(1), rs.getString(2))));
  }

  private int countByColumn(ForeignKey fk, UUID id) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM " + quote(fk.table()) + " WHERE " + quote(fk.column()) + " = ?",
        Integer.class,
        id);
  }

  private String quote(String identifier) {
    if (!identifier.matches("[a-z_]+")) {
      throw new IllegalArgumentException("Unexpected catalogue identifier");
    }
    return "\"" + identifier + "\"";
  }

  private Instant cutoff() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS).minus(30, ChronoUnit.DAYS);
  }

  private void schedule(UUID id, Instant requestedAt) {
    jdbc.update(
        "UPDATE users SET deletion_requested_at = ? WHERE id = ?",
        requestedAt == null ? null : Timestamp.from(requestedAt),
        id);
  }

  private Tree seedTree(UUID userId, boolean tombstone) {
    Timestamp deleted = tombstone ? Timestamp.from(clock.instant()) : null;
    UUID place = UuidV7.generate();
    jdbc.update(
        "INSERT INTO places (id, owner_id, name, deleted_at) VALUES (?, ?, 'Purge Place', ?)",
        place,
        userId,
        deleted);
    UUID exercise = UuidV7.generate();
    insertExercise(exercise, userId, deleted);
    UUID routine = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, place_id, deleted_at) VALUES (?, ?, 'Purge Routine', ?, ?)",
        routine,
        userId,
        place,
        deleted);
    UUID routineExercise = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, exercise_id, order_index, deleted_at, target_sets, target_set_reps, target_set_weights_kg) VALUES (?, ?, ?, 1, ?, 3, ARRAY['12','10','8'], ARRAY[60,NULL,80])",
        routineExercise,
        routine,
        exercise,
        deleted);
    insertShare(routine, userId, userId);
    UUID session = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, routine_id, place_id, performed_on, deleted_at) VALUES (?, ?, ?, ?, ?, ?)",
        session,
        userId,
        routine,
        place,
        PAST,
        deleted);
    UUID sessionExercise = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind, target_set_reps, deleted_at) VALUES (?, ?, ?, 1, 'STRENGTH', ARRAY['12','10','8'], ?)",
        sessionExercise,
        session,
        exercise,
        deleted);
    UUID exerciseSet = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercise_sets (id, session_exercise_id, set_index, deleted_at) VALUES (?, ?, 1, ?)",
        exerciseSet,
        sessionExercise,
        deleted);
    UUID issue = UuidV7.generate();
    jdbc.update(
        "INSERT INTO symptom_issues (id, user_id, title_encrypted, opened_on, deleted_at) VALUES (?, ?, ?, ?, ?)",
        issue,
        userId,
        new byte[] {1, 2, 3},
        PAST,
        deleted);
    UUID symptom = UuidV7.generate();
    jdbc.update(
        "INSERT INTO symptom_entries (id, user_id, occurred_on, body_region, severity, related_session_id, related_exercise_id, issue_id, deleted_at) VALUES (?, ?, ?, 'BACK', 3, ?, ?, ?, ?)",
        symptom,
        userId,
        PAST,
        session,
        exercise,
        issue,
        deleted);
    jdbc.update(
        "INSERT INTO body_measurements (id, user_id, measured_on, deleted_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        PAST,
        deleted);
    UUID token = seedCredentialsAndNotifications(userId);
    return new Tree(routine, routineExercise, session, sessionExercise, exerciseSet, token);
  }

  private UUID seedCredentialsAndNotifications(UUID userId) {
    jdbc.update(
        "INSERT INTO reminders (id, user_id, days_of_week, time_of_day, timezone) VALUES (?, ?, '{1}'::smallint[], '09:00', 'UTC')",
        UuidV7.generate(), userId);
    jdbc.update(
        "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh_key, auth_key) VALUES (?, ?, ?, 'key', 'auth')",
        UuidV7.generate(),
        userId,
        "https://push.example.com/" + UuidV7.generate());
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at) VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        hash(),
        UuidV7.generate(),
        Timestamp.from(clock.instant().plus(1, ChronoUnit.DAYS)));
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        hash(),
        Timestamp.from(clock.instant().plus(1, ChronoUnit.DAYS)));
    insertInvite(userId, userId);
    UUID token = UuidV7.generate();
    jdbc.update(
        "INSERT INTO api_tokens (id, user_id, name, token_hash, token_prefix) VALUES (?, ?, 'Purge Token', ?, '12345678')",
        token,
        userId,
        hash());
    jdbc.update(
        "INSERT INTO api_token_scopes (token_id, scope) VALUES (?, 'sessions:read')", token);
    seedOAuthGrant(userId);
    return token;
  }

  private void seedOAuthGrant(UUID userId) {
    UUID grant = UuidV7.generate();
    jdbc.update(
        "INSERT INTO oauth_grants (id, user_id, client_id, client_name, redirect_uri, resource) VALUES (?, ?, 'https://c.example/id', 'Client', 'https://c.example/cb', 'https://r.example/mcp')",
        grant,
        userId);
    jdbc.update(
        "INSERT INTO oauth_grant_scopes (grant_id, scope) VALUES (?, 'sessions:read')", grant);
    for (String kind : new String[] {"ACCESS", "REFRESH"}) {
      jdbc.update(
          "INSERT INTO oauth_tokens (id, grant_id, kind, token_hash, expires_at) VALUES (?, ?, ?, ?, ?)",
          UuidV7.generate(),
          grant,
          kind,
          hash(),
          Timestamp.from(clock.instant().plus(1, ChronoUnit.DAYS)));
    }
  }

  private int oauthRows(UUID userId) {
    return jdbc.queryForObject(
        "SELECT (SELECT count(*) FROM oauth_grants WHERE user_id = ?)"
            + " + (SELECT count(*) FROM oauth_grant_scopes s JOIN oauth_grants g ON g.id = s.grant_id WHERE g.user_id = ?)"
            + " + (SELECT count(*) FROM oauth_tokens t JOIN oauth_grants g ON g.id = t.grant_id WHERE g.user_id = ?)",
        Integer.class,
        userId,
        userId,
        userId);
  }

  private void insertExercise(UUID id, UUID owner, Timestamp deleted) {
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at) VALUES (?, ?, 'Purge Exercise', 'purge exercise', ?, ?)",
        id,
        owner,
        owner == null ? "FREE_EXERCISE_DB" : "USER",
        deleted);
  }

  private void insertInvite(UUID sender, UUID recipient) {
    jdbc.update(
        "INSERT INTO invites (id, code_hash, created_by, accepted_at, accepted_by) VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        hash(),
        sender,
        Timestamp.from(clock.instant()),
        recipient);
  }

  private void insertShare(UUID routine, UUID sender, UUID recipient) {
    jdbc.update(
        "INSERT INTO routine_shares (id, routine_id, shared_by_user_id, shared_with_user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
        UuidV7.generate(),
        routine,
        sender,
        recipient);
  }

  private UUID insertReusableLinkAndAcceptance(UUID routine, UUID sharer, UUID acceptor) {
    UUID link = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routine_shares (id, routine_id, shared_by_user_id, share_token, reusable, status) VALUES (?, ?, ?, ?, true, 'PENDING')",
        link,
        routine,
        sharer,
        hash());
    jdbc.update(
        "INSERT INTO routine_shares (id, routine_id, shared_by_user_id, shared_with_user_id, link_share_id, status, responded_at) VALUES (?, ?, ?, ?, ?, 'ACCEPTED', ?)",
        UuidV7.generate(),
        routine,
        sharer,
        acceptor,
        link,
        Timestamp.from(clock.instant()));
    return link;
  }

  private String hash() {
    return UUID.randomUUID().toString().replace("-", "")
        + UUID.randomUUID().toString().replace("-", "");
  }

  private void assertChildrenGone(Tree tree) {
    assertThat(count("routine_exercises", "id", tree.routineExercise())).isZero();
    assertThat(count("session_exercises", "id", tree.sessionExercise())).isZero();
    assertThat(count("exercise_sets", "id", tree.exerciseSet())).isZero();
    assertThat(count("api_token_scopes", "token_id", tree.token())).isZero();
  }

  private void assertChildrenRemain(Tree tree) {
    assertThat(count("routines", "id", tree.routine())).isOne();
    assertThat(count("routine_exercises", "id", tree.routineExercise())).isOne();
    assertThat(count("workout_sessions", "id", tree.session())).isOne();
    assertThat(count("session_exercises", "id", tree.sessionExercise())).isOne();
    assertThat(count("exercise_sets", "id", tree.exerciseSet())).isOne();
    assertThat(count("api_token_scopes", "token_id", tree.token())).isOne();
  }

  private int count(String table, String column, UUID id) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
  }

  private record ForeignKey(String table, String column) {}

  private record Tree(
      UUID routine,
      UUID routineExercise,
      UUID session,
      UUID sessionExercise,
      UUID exerciseSet,
      UUID token) {}
}
