package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.response.SetEntry;

/**
 * The four filters the query owns, each asserted on its own, plus owner scoping. Every test here
 * fails for a different reason if one predicate is dropped.
 */
@Transactional
class EligibleSetsQueryIT extends AbstractIntegrationTest {

  private static final java.sql.Timestamp TOMBSTONE =
      java.sql.Timestamp.valueOf(LocalDate.of(2026, 8, 20).atStartOfDay());

  @Autowired private WorkoutSessionService sessions;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Eligible Sets Probe");
    return id;
  }

  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source, version) "
            + "VALUES (?, ?, ?, 'USER', 0)",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private UUID insertSession(UUID userId, LocalDate on, String status, boolean tombstoned) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions "
            + "(id, user_id, performed_on, status, completed_at, deleted_at, version) "
            + "VALUES (?, ?, ?, ?, ?, ?, 0)",
        id,
        userId,
        on,
        status,
        "COMPLETED".equals(status) ? java.sql.Timestamp.valueOf(on.atStartOfDay()) : null,
        tombstoned ? TOMBSTONE : null);
    return id;
  }

  private UUID insertEntry(UUID sessionId, UUID exerciseId, boolean tombstoned) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises "
            + "(id, session_id, exercise_id, order_index, kind, deleted_at, version) "
            + "VALUES (?, ?, ?, 0, 'STRENGTH', ?, 0)",
        id,
        sessionId,
        exerciseId,
        tombstoned ? TOMBSTONE : null);
    return id;
  }

  private void insertSet(
      UUID entryId,
      short index,
      String type,
      Short reps,
      String weight,
      boolean completed,
      boolean tombstoned) {
    jdbc.update(
        "INSERT INTO exercise_sets "
            + "(id, session_exercise_id, set_index, set_type, reps, weight_kg, per_side, "
            + " is_completed, deleted_at, version) "
            + "VALUES (?, ?, ?, ?, ?, ?, false, ?, ?, 0)",
        UuidV7.generate(),
        entryId,
        index,
        type,
        reps,
        weight == null ? null : new BigDecimal(weight),
        completed,
        tombstoned ? TOMBSTONE : null);
  }

  /** A completed, live, is_completed set on a live entry of a completed session. */
  private UUID seedOneGoodSet(UUID user, UUID exercise) {
    UUID session = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", false);
    UUID entry = insertEntry(session, exercise, false);
    insertSet(entry, (short) 0, "WORKING", (short) 8, "60.00", true, false);
    return session;
  }

  @Test
  void should_excludeTheSet_when_itsSessionIsADraft() {
    // given
    UUID user = insertUser("es-draft@example.com");
    UUID exercise = insertExercise("Bench ES Draft");
    seedOneGoodSet(user, exercise);
    UUID draft = insertSession(user, LocalDate.of(2026, 8, 9), "DRAFT", false);
    insertSet(
        insertEntry(draft, exercise, false), (short) 0, "WORKING", (short) 5, "99.00", true, false);

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then — only the completed session's set survives
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_projectDistanceKm_when_theEligibleSetCarriesDistance() {
    // Given
    UUID user = insertUser("es-distance@example.com");
    UUID exercise = insertExercise("Treadmill ES Distance");
    UUID session = seedOneGoodSet(user, exercise);
    jdbc.update(
        "UPDATE exercise_sets SET distance_km = ? "
            + "WHERE session_exercise_id = (SELECT id FROM session_exercises WHERE session_id = ?)",
        new BigDecimal("5.000"),
        session);

    // When
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // Then
    assertThat(rows)
        .singleElement()
        .satisfies(row -> assertThat(row.distanceKm()).isEqualByComparingTo("5.000"));
  }

  @Test
  void should_excludeTheSet_when_theSetIsTombstoned() {
    // given
    UUID user = insertUser("es-set-tomb@example.com");
    UUID exercise = insertExercise("Bench ES SetTomb");
    UUID session = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", false);
    UUID entry = insertEntry(session, exercise, false);
    insertSet(entry, (short) 0, "WORKING", (short) 8, "60.00", true, false);
    insertSet(entry, (short) 1, "WORKING", (short) 8, "99.00", true, true);

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_excludeTheSet_when_itsSessionIsTombstoned() {
    // given
    UUID user = insertUser("es-session-tomb@example.com");
    UUID exercise = insertExercise("Bench ES SessionTomb");
    seedOneGoodSet(user, exercise);
    UUID tombstonedSession = insertSession(user, LocalDate.of(2026, 8, 2), "COMPLETED", true);
    insertSet(
        insertEntry(tombstonedSession, exercise, false),
        (short) 0,
        "WORKING",
        (short) 8,
        "99.00",
        true,
        false);

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_excludeTheSet_when_itsSessionExerciseIsTombstoned() {
    // given
    UUID user = insertUser("es-entry-tomb@example.com");
    UUID exercise = insertExercise("Bench ES EntryTomb");
    seedOneGoodSet(user, exercise);
    UUID session = insertSession(user, LocalDate.of(2026, 8, 2), "COMPLETED", false);
    insertSet(
        insertEntry(session, exercise, true),
        (short) 0,
        "WORKING",
        (short) 8,
        "99.00",
        true,
        false);

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_excludeTheSet_when_itWasNotCompleted() {
    // given — the divergence from LastValuesReader, pinned deliberately (spec §3)
    UUID user = insertUser("es-not-done@example.com");
    UUID exercise = insertExercise("Bench ES NotDone");
    UUID session = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", false);
    UUID entry = insertEntry(session, exercise, false);
    insertSet(entry, (short) 0, "WORKING", (short) 8, "60.00", true, false);
    insertSet(entry, (short) 1, "WORKING", (short) 8, "99.00", false, false);

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_excludeTheEntry_when_itCarriesNoExerciseId() {
    // given — a customName-only entry, permitted by BR-01 and invisible to analytics (spec R5)
    UUID user = insertUser("es-custom@example.com");
    UUID exercise = insertExercise("Bench ES Custom");
    seedOneGoodSet(user, exercise);
    UUID session = insertSession(user, LocalDate.of(2026, 8, 3), "COMPLETED", false);
    UUID adHoc = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises "
            + "(id, session_id, custom_name, order_index, kind, version) "
            + "VALUES (?, ?, 'Sandbag carry', 0, 'STRENGTH', 0)",
        adHoc,
        session);
    insertSet(adHoc, (short) 0, "WORKING", (short) 8, "99.00", true, false);

    // when — asked across every exercise, which is how personal records read
    List<SetEntry> rows = sessions.eligibleSets(user, null, null, null);

    // then
    assertThat(rows).singleElement().satisfies(r -> assertThat(r.exerciseId()).isEqualTo(exercise));
  }

  @Test
  void should_returnOnlyTheCallersOwnSets_when_twoUsersShareAnExercise() {
    // given — the only shape that catches a missing user_id predicate
    UUID mine = insertUser("es-mine@example.com");
    UUID theirs = insertUser("es-theirs@example.com");
    UUID exercise = insertExercise("Bench ES Shared");
    seedOneGoodSet(mine, exercise);
    UUID otherSession = insertSession(theirs, LocalDate.of(2026, 8, 4), "COMPLETED", false);
    insertSet(
        insertEntry(otherSession, exercise, false),
        (short) 0,
        "WORKING",
        (short) 8,
        "99.00",
        true,
        false);

    // when
    List<SetEntry> rows = sessions.eligibleSets(mine, exercise, null, null);

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(r -> assertThat(r.weightKg()).isEqualByComparingTo("60.00"));
  }

  @Test
  void should_honourBothDateBounds_when_theyAreGiven() {
    // given — a session on the `to` boundary itself, so "inclusive at both ends" is actually
    // pinned rather than merely claimed: changing `<=` to `<` on the `to` predicate would drop it
    UUID user = insertUser("es-range@example.com");
    UUID exercise = insertExercise("Bench ES Range");
    for (LocalDate on :
        List.of(
            LocalDate.of(2026, 7, 1),
            LocalDate.of(2026, 8, 1),
            LocalDate.of(2026, 8, 31),
            LocalDate.of(2026, 9, 1))) {
      UUID s = insertSession(user, on, "COMPLETED", false);
      insertSet(
          insertEntry(s, exercise, false), (short) 0, "WORKING", (short) 8, "60.00", true, false);
    }

    // when
    List<SetEntry> rows =
        sessions.eligibleSets(user, exercise, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31));

    // then — inclusive at both ends
    assertThat(rows)
        .extracting(SetEntry::performedOn)
        .containsExactly(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31));
  }

  @Test
  void should_returnSetsInChronologicalOrder_when_sessionsAreInsertedOutOfDateOrder() {
    // given — inserted out of date order, and two sessions share one date
    UUID user = insertUser("es-order@example.com");
    UUID exercise = insertExercise("Bench ES Order");

    UUID last = insertSession(user, LocalDate.of(2026, 8, 20), "COMPLETED", false);
    insertSet(
        insertEntry(last, exercise, false), (short) 0, "WORKING", (short) 8, "80.00", true, false);

    UUID first = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", false);
    insertSet(
        insertEntry(first, exercise, false), (short) 0, "WORKING", (short) 8, "60.00", true, false);

    UUID sameDateA = insertSession(user, LocalDate.of(2026, 8, 10), "COMPLETED", false);
    insertSet(
        insertEntry(sameDateA, exercise, false),
        (short) 0,
        "WORKING",
        (short) 8,
        "70.00",
        true,
        false);
    UUID sameDateB = insertSession(user, LocalDate.of(2026, 8, 10), "COMPLETED", false);
    insertSet(
        insertEntry(sameDateB, exercise, false),
        (short) 0,
        "WORKING",
        (short) 8,
        "71.00",
        true,
        false);
    boolean aBeforeB = sameDateA.toString().compareTo(sameDateB.toString()) <= 0;
    UUID earlierOfPair = aBeforeB ? sameDateA : sameDateB;
    UUID laterOfPair = aBeforeB ? sameDateB : sameDateA;

    // when
    List<SetEntry> rows = sessions.eligibleSets(user, exercise, null, null);

    // then — ascending performedOn across the whole list, the same-date pair tie-broken by
    // ascending session id
    assertThat(rows).extracting(SetEntry::performedOn).isSorted();
    assertThat(rows)
        .extracting(SetEntry::sessionId)
        .containsExactly(first, earlierOfPair, laterOfPair, last);
  }
}
