package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.LastValuesResponse;

/**
 * {@link LastValuesReader#read}, isolating the one narrowing {@link LastValuesIT} never sets up:
 * two exercises whose winning sessions differ, where each exercise also appears — with a losing set
 * — in the other's winning session. Split into its own class rather than added to {@code
 * LastValuesIT} because that file is already close to Checkstyle's {@code FileLength max=300}.
 *
 * <p>{@code sessionExerciseRepository}'s cross-product finder, asked for sessions {A, B} and
 * exercises {X, Y}, returns every {@code (session, exercise)} pair present in either session — X in
 * A, Y in A and Y in B — not just each exercise's winning pair. {@code LastValuesReader} filters
 * that cross product down to {@code {A:X, B:Y}} before any set is loaded. Deleting that filter
 * would let Y's 10.00 set from session A (a session Y did not win) leak into Y's reported history
 * alongside its real, winning 50.00 set from session B.
 */
@Transactional
class LastValuesCrossProductIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private LastValuesReader lastValuesReader;
  @Autowired private JdbcTemplate jdbc;

  // Copied from LastValuesIT / LastValuesQueryIT — AbstractIntegrationTest supplies neither jdbc
  // nor these helpers.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Last Values Cross Product Probe");
    return id;
  }

  private UUID insertCatalogueExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'FREE_EXERCISE_DB')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private UUID createCompletedSession(
      UUID userId, LocalDate performedOn, List<SessionExerciseFields> exercises) {
    return workoutSessionService
        .create(
            userId,
            new CreateSessionRequest(
                UuidV7.generate(),
                performedOn,
                null,
                SessionStatus.COMPLETED,
                null,
                Instant.parse("2026-08-10T12:00:00Z"),
                null,
                null,
                null,
                null,
                null,
                exercises),
            null)
        .id();
  }

  private static SessionExerciseFields exercise(
      UUID id, UUID exerciseId, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        null,
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  private static ExerciseSetFields set(UUID id, short setIndex, String weightKg) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        null,
        new BigDecimal(weightKg),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void should_notLeakTheOtherExercisesSetIntoAWinningPair_when_bothSessionsNameBothExercises() {
    // given — session A wins for X; session B wins for Y; both sessions also name the *other*
    // exercise, at a lower weight, so a missing narrowing would surface as extra or wrong sets
    UUID user = insertUser(uniqueEmail("last-values-cross-product"));
    UUID exerciseX = insertCatalogueExercise("Cross Product Squat");
    UUID exerciseY = insertCatalogueExercise("Cross Product Row");

    UUID xInASetId = UuidV7.generate();
    UUID yInASetId = UuidV7.generate();
    UUID sessionA =
        createCompletedSession(
            user,
            LocalDate.parse("2026-08-01"),
            List.of(
                exercise(
                    UuidV7.generate(),
                    exerciseX,
                    (short) 0,
                    List.of(set(xInASetId, (short) 0, "70.00"))),
                exercise(
                    UuidV7.generate(),
                    exerciseY,
                    (short) 1,
                    List.of(set(yInASetId, (short) 0, "10.00")))));

    UUID yInBSetId = UuidV7.generate();
    UUID sessionB =
        createCompletedSession(
            user,
            LocalDate.parse("2026-08-10"),
            List.of(
                exercise(
                    UuidV7.generate(),
                    exerciseY,
                    (short) 0,
                    List.of(set(yInBSetId, (short) 0, "50.00")))));

    // when
    LastValuesResponse response =
        lastValuesReader.read(user, new LastValuesCriteria(List.of(exerciseX, exerciseY)));

    // then — X's history is exactly its session-A set, attributed to session A
    assertThat(response.items()).hasSize(2);
    ExerciseLastValues xValues =
        response.items().stream()
            .filter(item -> item.exerciseId().equals(exerciseX))
            .findFirst()
            .orElseThrow();
    assertThat(xValues.sessionId()).isEqualTo(sessionA);
    assertThat(xValues.sets()).extracting(set -> set.id()).containsExactly(xInASetId);

    // and — Y's history is exactly its session-B set (50.00), not session A's 10.00 leftover
    ExerciseLastValues yValues =
        response.items().stream()
            .filter(item -> item.exerciseId().equals(exerciseY))
            .findFirst()
            .orElseThrow();
    assertThat(yValues.sessionId()).isEqualTo(sessionB);
    assertThat(yValues.sets()).extracting(set -> set.id()).containsExactly(yInBSetId);
  }
}
