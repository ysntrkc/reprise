package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.ExportRowBuilder;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * The half of the import that writes, against real PostgreSQL. Every claim here is about rows: what
 * a confirm creates, what a second confirm of the same file does <em>not</em> create, and what the
 * write path refuses.
 *
 * <p>Two real users, for the reason {@code ImportOwnershipIT} states: a mocked second account
 * cannot fail an ownership assertion, because the repository it stands in for is the thing tested.
 */
@Transactional
@AutoConfigureMockMvc
class ImportConfirmIT extends AbstractIntegrationTest {

  private static final String ENDPOINT = "/api/v1/import/sessions/confirm";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  private UUID mine;
  private UUID theirs;
  private UUID squatId;

  @BeforeEach
  void twoRealUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    mine = fixture.user().id();
    theirs = fixture.user().id();
    squatId = fixture.exercise("Back Squat");
  }

  @AfterEach
  void emptyTheSystemAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  static Stream<Arguments> negatives() {
    return Stream.of(
        arg("durationSeconds", r -> r.sessionDurationSeconds(-1)),
        arg("exercises[0].targetSets", r -> r.targetSets((short) -1)),
        arg("exercises[0].targetReps", r -> r.targetReps((short) -1)),
        arg("exercises[0].targetDurationSeconds", r -> r.targetDurationSeconds(-1)),
        arg("exercises[0].targetRestSeconds", r -> r.targetRestSeconds((short) -1)),
        arg("exercises[0].sets[0].reps", r -> r.reps((short) -1)),
        arg("exercises[0].sets[0].durationSeconds", r -> r.setDurationSeconds(-1)),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("-0.5"))),
        arg("exercises[0].sets[0].rpm", r -> r.rpm((short) -1)),
        arg("exercises[0].sets[0].restSeconds", r -> r.restSeconds((short) -1)));
  }

  private static Arguments arg(String path, UnaryOperator<ExportRowBuilder> mutation) {
    return Arguments.of(path, mutation);
  }

  private ExportRowBuilder validRow(UUID sessionId) {
    return ExportRowBuilder.row()
        .sessionId(sessionId)
        .performedOn(LocalDate.of(2026, 9, 30))
        .exerciseId(squatId)
        .exerciseName("Back Squat")
        .orderIndex((short) 0)
        .setIndex((short) 0)
        .reps((short) 5);
  }

  @Test
  void should_refuseNestedNegativeReps_when_confirmed() throws Exception {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 9, 30))
            .exerciseId(squatId)
            .exerciseName("Back Squat")
            .setIndex((short) 0)
            .reps((short) -1)
            .build();

    // When / Then
    confirm(mine, List.of(row), List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].reps"));
    assertThat(sessionCount()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("negatives")
  void should_refuseAndWriteNothing_when_aNewSessionCarriesANegative(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given
    SessionExportRow row = mutation.apply(validRow(UuidV7.generate())).build();

    // When / Then
    confirm(mine, List.of(row), List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(path));
    assertThat(sessionCount()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("negatives")
  void should_leaveThePriorSessionUnchanged_when_aReplacementCarriesANegative(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given: a valid session already imported, every bounded number set to 7
    UUID sessionId = UuidV7.generate();
    confirm(mine, List.of(withEverySevenBaseline(validRow(sessionId)).build()), List.of())
        .andExpect(status().isOk());

    // When: the same session id arrives again with one of them negative
    confirm(
            mine,
            List.of(mutation.apply(withEverySevenBaseline(validRow(sessionId))).build()),
            List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(path));

    // Then: every stored bounded column, the mutated one included, still holds the first import
    Map<String, Object> stored =
        jdbc.queryForMap(
            """
            SELECT w.duration_seconds, e.target_sets, e.target_reps, e.target_duration_seconds,
                   e.target_rest_seconds, s.reps, s.duration_seconds AS set_duration_seconds,
                   s.distance_km, s.rpm, s.rest_seconds
            FROM workout_sessions w
            JOIN session_exercises e ON e.session_id = w.id AND e.deleted_at IS NULL
            JOIN exercise_sets s ON s.session_exercise_id = e.id AND s.deleted_at IS NULL
            WHERE w.id = ?
            """,
            sessionId);
    assertThat(stored.values())
        .allSatisfy(v -> assertThat(((Number) v).doubleValue()).isEqualTo(7.0));
  }

  @Test
  void should_refusePrecisionWithoutPreview_when_confirmIsCalledDirectly() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row = validRow(sessionId).weightKg(new BigDecimal("-20.251")).build();

    // When / Then
    confirm(mine, List.of(row), List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].weightKg"));
    assertThat(sessionCount()).isZero();
    assertThat(liveSets(sessionId)).isZero();
  }

  static Stream<Arguments> unstorableDecimals() {
    return Stream.of(
        arg("exercises[0].sets[0].weightKg", r -> r.weightKg(new BigDecimal("20.251"))),
        arg("exercises[0].sets[0].weightKg", r -> r.weightKg(new BigDecimal("10000"))),
        arg("exercises[0].targetWeightKg", r -> r.targetWeightKg(new BigDecimal("20.251"))),
        arg("exercises[0].targetWeightKg", r -> r.targetWeightKg(new BigDecimal("-10000"))),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("0.0001"))),
        arg("exercises[0].sets[0].distanceKm", r -> r.distanceKm(new BigDecimal("1000"))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unstorableDecimals")
  void should_refuseAndWriteNothing_when_aNewSessionCarriesAnUnstorableDecimal(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row = mutation.apply(validRow(sessionId)).build();

    // When / Then
    confirm(mine, List.of(row), List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(path));
    assertThat(sessionCount()).isZero();
    assertThat(liveSets(sessionId)).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unstorableDecimals")
  void should_leaveThePriorSessionUnchanged_when_aReplacementCarriesAnUnstorableDecimal(
      String path, UnaryOperator<ExportRowBuilder> mutation) throws Exception {
    // Given: a valid session already imported with storable decimals
    UUID sessionId = UuidV7.generate();
    SessionExportRow first =
        validRow(sessionId)
            .weightKg(new BigDecimal("20.25"))
            .targetWeightKg(new BigDecimal("30.5"))
            .distanceKm(new BigDecimal("1.5"))
            .build();
    confirm(mine, List.of(first), List.of()).andExpect(status().isOk());

    // When: the same session id arrives again with one decimal unstorable
    SessionExportRow second =
        mutation
            .apply(
                validRow(sessionId)
                    .weightKg(new BigDecimal("20.25"))
                    .targetWeightKg(new BigDecimal("30.5"))
                    .distanceKm(new BigDecimal("1.5")))
            .build();
    confirm(mine, List.of(second), List.of())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(path));

    // Then: the stored columns, read by name, still hold the first import
    Map<String, Object> stored =
        jdbc.queryForMap(
            """
            SELECT e.target_weight_kg, s.weight_kg, s.distance_km
            FROM session_exercises e
            JOIN exercise_sets s ON s.session_exercise_id = e.id AND s.deleted_at IS NULL
            WHERE e.session_id = ? AND e.deleted_at IS NULL
            """,
            sessionId);
    assertThat((BigDecimal) stored.get("weight_kg")).isEqualByComparingTo("20.25");
    assertThat((BigDecimal) stored.get("target_weight_kg")).isEqualByComparingTo("30.5");
    assertThat((BigDecimal) stored.get("distance_km")).isEqualByComparingTo("1.5");
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void should_rollBackEverySession_when_aLaterSessionHasAnOverPreciseWeight() throws Exception {
    // Given: a valid session, then one whose only fault is a weight the column cannot store.
    // Runs outside the test transaction so the rollback under test is the service's own.
    SessionExportRow good = validRow(UuidV7.generate()).build();
    SessionExportRow bad =
        validRow(UuidV7.generate())
            .performedOn(LocalDate.of(2026, 10, 1))
            .weightKg(new BigDecimal("20.251"))
            .build();

    // When
    confirm(mine, List.of(good, bad), List.of()).andExpect(status().isBadRequest());

    // Then
    assertThat(sessionCount()).isZero();
  }

  private static ExportRowBuilder withEverySevenBaseline(ExportRowBuilder row) {
    return row.sessionDurationSeconds(7)
        .targetSets((short) 7)
        .targetReps((short) 7)
        .targetDurationSeconds(7)
        .targetRestSeconds((short) 7)
        .reps((short) 7)
        .setDurationSeconds(7)
        .distanceKm(new BigDecimal("7"))
        .rpm((short) 7)
        .restSeconds((short) 7);
  }

  @Test
  void should_importAndReadBackZeros_when_everyBoundedNumberIsZero() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row =
        validRow(sessionId)
            .sessionDurationSeconds(0)
            .targetSets((short) 0)
            .targetReps((short) 0)
            .targetDurationSeconds(0)
            .targetRestSeconds((short) 0)
            .reps((short) 0)
            .setDurationSeconds(0)
            .distanceKm(BigDecimal.ZERO)
            .rpm((short) 0)
            .restSeconds((short) 0)
            .build();

    // When
    confirm(mine, List.of(row), List.of()).andExpect(status().isOk());

    // Then
    Map<String, Object> session =
        jdbc.queryForMap("SELECT duration_seconds FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(session.get("duration_seconds")).isEqualTo(0);
    Map<String, Object> set =
        jdbc.queryForMap(
            """
            SELECT s.reps, s.duration_seconds, s.distance_km, s.rpm, s.rest_seconds,
                   e.target_sets, e.target_reps, e.target_duration_seconds, e.target_rest_seconds
            FROM exercise_sets s JOIN session_exercises e ON e.id = s.session_exercise_id
            WHERE e.session_id = ?
            """,
            sessionId);
    assertThat(set.values()).allSatisfy(v -> assertThat(((Number) v).doubleValue()).isZero());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void should_rollBackEverySessionAndCreatedExercise_when_aLaterSessionIsInvalid()
      throws Exception {
    // Given: a valid session, then one with a negative that also names a CREATE exercise. Runs
    // outside the test transaction so the rollback under test is the service's own.
    SessionExportRow good = validRow(UuidV7.generate()).build();
    SessionExportRow bad =
        ExportRowBuilder.row()
            .sessionId(UuidV7.generate())
            .performedOn(LocalDate.of(2026, 10, 1))
            .exerciseName("Cossack Squat")
            .orderIndex((short) 0)
            .setIndex((short) 0)
            .reps((short) -1)
            .build();
    long exercisesBefore = jdbc.queryForObject("SELECT count(*) FROM exercises", Long.class);

    // When
    confirm(
            mine,
            List.of(good, bad),
            List.of(new NameDecision("Cossack Squat", NameAction.CREATE, null)))
        .andExpect(status().isBadRequest());

    // Then
    assertThat(sessionCount()).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM exercises", Long.class))
        .isEqualTo(exercisesBefore);
  }

  @Test
  void should_writeTheSessionAndItsSets_when_everyRowResolves() throws Exception {
    // Given: two sets of one exercise, both pointing at an exercise the user may reference
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows =
        List.of(set(sessionId, (short) 1, "100.0"), set(sessionId, (short) 2, "102.5"));

    // When
    confirm(mine, rows, List.of())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1))
        .andExpect(jsonPath("$.updated").value(0))
        .andExpect(jsonPath("$.skipped").value(0));

    // Then: the session is the caller's, and both sets landed under one exercise
    assertThat(owner(sessionId)).isEqualTo(mine);
    assertThat(liveSets(sessionId)).isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE session_id = ?",
                Long.class,
                sessionId))
        .isEqualTo(1);
    // compareTo, not equals: the column's scale is the column's business, the value is ours
    assertThat(
            jdbc.queryForList(
                """
                SELECT s.weight_kg FROM exercise_sets s
                JOIN session_exercises e ON e.id = s.session_exercise_id
                WHERE e.session_id = ? ORDER BY s.set_index
                """,
                BigDecimal.class,
                sessionId))
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("100.0"), new BigDecimal("102.5"));
  }

  @Test
  void should_replaceRatherThanDuplicate_when_theSameFileIsImportedTwice() throws Exception {
    // Given: a file already imported once
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows = List.of(set(sessionId, (short) 1, "100.0"));
    confirm(mine, rows, List.of()).andExpect(status().isOk());

    // When: the same file arrives again -- the ordinary accident, and the one an id exists for
    confirm(mine, rows, List.of())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(0))
        .andExpect(jsonPath("$.updated").value(1));

    // Then: one session, one set. A second copy of a training day is worse than a failed import.
    assertThat(sessionCount()).isEqualTo(1);
    assertThat(liveSets(sessionId)).isEqualTo(1);
  }

  @Test
  void should_bringTheTrainingBack_when_aFileIsRestoredAfterItsSessionWasDeleted()
      throws Exception {
    // Given: a session imported once, then deleted -- the ordinary reason to reach for a backup
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows = List.of(set(sessionId, (short) 1, "100.0"));
    confirm(mine, rows, List.of()).andExpect(status().isOk());
    jdbc.update("UPDATE workout_sessions SET deleted_at = now() WHERE id = ?", sessionId);

    // When: the same file is confirmed again
    confirm(mine, rows, List.of())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1))
        .andExpect(jsonPath("$.updated").value(0));

    // Then: the training is back, as a NEW row. Its id is taken by the tombstone, and reviving
    // that row would undo a delete every other device has already synced -- so the session, its
    // exercise and its set all arrive under fresh ids, and the tombstone stays deleted.
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE user_id = ? AND deleted_at IS NULL",
                Long.class,
                mine))
        .isEqualTo(1L);
    UUID restored =
        jdbc.queryForObject(
            "SELECT id FROM workout_sessions WHERE user_id = ? AND deleted_at IS NULL",
            UUID.class,
            mine);
    assertThat(restored).isNotEqualTo(sessionId);
    assertThat(liveSets(restored)).isEqualTo(1);
  }

  @Test
  void should_refuseTheConfirm_when_anUnresolvedNameCarriesNoDecision() throws Exception {
    // Given: a row naming an exercise this account cannot reference, and no answer for it
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows = List.of(unresolved(sessionId, "Cossack Squat", (short) 1));

    // When / Then: the preview asked the question, so the confirm requires the answer. Writing the
    // name as free text instead would let a caller that is not the screen import a year of history
    // in which every exercise matches nothing, and never be told.
    confirm(mine, rows, List.of())
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Cossack Squat")));
    assertThat(sessionCount()).isZero();
  }

  @Test
  void should_createOneExercisePerName_when_theCallerAnswersCreate() throws Exception {
    // Given: two rows naming the same unknown exercise
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows =
        List.of(
            unresolved(sessionId, "Cossack Squat", (short) 1),
            unresolved(sessionId, "Cossack Squat", (short) 2));

    // When
    confirm(mine, rows, List.of(new NameDecision("Cossack Squat", NameAction.CREATE, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1));

    // Then: one custom exercise, owned by the caller, used by both rows
    List<UUID> created =
        jdbc.queryForList(
            "SELECT id FROM exercises WHERE owner_id = ? AND name = ?",
            UUID.class,
            mine,
            "Cossack Squat");
    assertThat(created).hasSize(1);
    assertThat(exerciseIdsOf(sessionId)).containsExactly(created.get(0));
  }

  @Test
  void should_useTheNamedExercise_when_theCallerAnswersLink() throws Exception {
    // Given: a row whose name the catalogue spells differently
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows = List.of(unresolved(sessionId, "Squats (barbell)", (short) 1));

    // When: the caller says which exercise that is
    confirm(mine, rows, List.of(new NameDecision("Squats (barbell)", NameAction.LINK, squatId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1));

    // Then: no new exercise was invented
    assertThat(exerciseIdsOf(sessionId)).containsExactly(squatId);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM exercises", Long.class)).isEqualTo(1L);
  }

  @Test
  void should_dropTheRowsAndSayHowMany_when_theCallerAnswersSkip() throws Exception {
    // Given: one row that resolves and one the caller does not want
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows =
        List.of(set(sessionId, (short) 1, "100.0"), unresolved(sessionId, "Sled Push", (short) 1));

    // When
    confirm(mine, rows, List.of(new NameDecision("Sled Push", NameAction.SKIP, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1))
        .andExpect(jsonPath("$.skipped").value(1));

    // Then: the skipped name left nothing behind -- not a row, not an exercise
    assertThat(exerciseIdsOf(sessionId)).containsExactly(squatId);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM exercises", Long.class)).isEqualTo(1L);
  }

  @Test
  void should_refuseTheWholeImportAndWriteNothing_when_aRowNamesAnotherUsersSession()
      throws Exception {
    // Given: their session, and a payload that claims it
    UUID theirSession = fixture.session(theirs, LocalDate.of(2026, 6, 1)).id();
    List<SessionExportRow> rows =
        List.of(set(theirSession, (short) 1, "100.0"), set(UuidV7.generate(), (short) 1, "60.0"));
    long before = sessionCount();

    // When/Then: 403, and the innocent row of the same payload did not land either
    confirm(mine, rows, List.of()).andExpect(status().isForbidden());
    assertThat(sessionCount()).isEqualTo(before);
  }

  @Test
  void should_refuseALink_when_theExerciseBelongsToAnotherAccount() throws Exception {
    // Given: an exercise only they may see
    UUID theirExercise = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source)
        VALUES (?, ?, ?, ?, 'USER')
        """,
        theirExercise,
        theirs,
        "Their Private Lift",
        "their private lift");
    UUID sessionId = UuidV7.generate();
    List<SessionExportRow> rows = List.of(unresolved(sessionId, "Mystery Lift", (short) 1));

    // When/Then: a decision is a claim about an id, and it is checked like any other
    confirm(mine, rows, List.of(new NameDecision("Mystery Lift", NameAction.LINK, theirExercise)))
        .andExpect(status().isForbidden());
    assertThat(sessionCount()).isZero();
  }

  @Test
  void should_refuseAConfirmThatCarriesNoRows() throws Exception {
    confirm(mine, List.of(), List.of()).andExpect(status().isBadRequest());
  }

  @Test
  void should_refuseAnAnonymousCaller() throws Exception {
    mockMvc
        .perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        new ImportConfirmRequest(
                            List.of(set(UuidV7.generate(), (short) 1, "100.0")), List.of()))))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_arriveCompleted_when_summaryFileHasNoStatus() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row =
        ExportRowBuilder.row()
            .sessionId(sessionId)
            .performedOn(LocalDate.of(2026, 6, 1))
            .exerciseId(squatId)
            .exerciseName("Back Squat")
            .orderIndex((short) 0)
            .setIndex((short) 0)
            .reps((short) 5)
            .weightKg(new BigDecimal("100"))
            .build();

    // When
    confirm(mine, List.of(row), List.of()).andExpect(status().isOk());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
    assertThat(
            jdbc.queryForObject(
                    "SELECT completed_at FROM workout_sessions WHERE id = ?",
                    Timestamp.class,
                    sessionId)
                .toInstant())
        .isEqualTo(Instant.parse("2026-06-01T12:00:00Z"));
  }

  @Test
  void should_arriveCardio_when_foreignTreadmillRowHasNoKind() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row =
        ExportRowBuilder.row()
            .sessionId(sessionId)
            .performedOn(LocalDate.of(2026, 6, 1))
            .exerciseName("Treadmill")
            .orderIndex((short) 0)
            .setIndex((short) 0)
            .setDurationSeconds(1800)
            .distanceKm(new BigDecimal("5.000"))
            .build();

    // When
    confirm(mine, List.of(row), List.of(new NameDecision("Treadmill", NameAction.CREATE, null)))
        .andExpect(status().isOk());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT kind FROM session_exercises WHERE session_id = ?", String.class, sessionId))
        .isEqualTo("CARDIO");
    assertThat(
            jdbc.queryForObject(
                "SELECT s.distance_km FROM exercise_sets s JOIN session_exercises e ON e.id = s.session_exercise_id WHERE e.session_id = ?",
                BigDecimal.class,
                sessionId))
        .isEqualByComparingTo("5.000");
    assertThat(
            jdbc.queryForObject(
                "SELECT s.duration_seconds FROM exercise_sets s JOIN session_exercises e ON e.id = s.session_exercise_id WHERE e.session_id = ?",
                Integer.class,
                sessionId))
        .isEqualTo(1800);
  }

  @Test
  void should_stayDraft_when_fullFileSaysDraft() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row =
        ExportRowBuilder.row()
            .sessionId(sessionId)
            .performedOn(LocalDate.of(2026, 6, 1))
            .status("DRAFT")
            .build();

    // When
    confirm(mine, List.of(row), List.of()).andExpect(status().isOk());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("DRAFT");
    assertThat(
            jdbc.queryForObject(
                "SELECT completed_at FROM workout_sessions WHERE id = ?",
                Timestamp.class,
                sessionId))
        .isNull();
  }

  @Test
  void should_refuseReopen_when_importedSessionIsOlderThan48Hours() throws Exception {
    // Given
    UUID sessionId = UuidV7.generate();
    SessionExportRow row =
        ExportRowBuilder.row().sessionId(sessionId).performedOn(LocalDate.of(2026, 6, 1)).build();
    confirm(mine, List.of(row), List.of()).andExpect(status().isOk());
    Integer version =
        jdbc.queryForObject(
            "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/workout-sessions/{id}/reopen", sessionId)
                .header("If-Match", String.valueOf(version))
                .with(authentication(token(mine))))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void should_refuseTheWholeFile_when_oneSessionWouldReopenAnOldCompletedSession()
      throws Exception {
    // given: an old session imported once — written COMPLETED at its noon-UTC estimate
    UUID oldSession = UuidV7.generate();
    SessionExportRow first =
        ExportRowBuilder.row().sessionId(oldSession).performedOn(LocalDate.of(2026, 6, 1)).build();
    confirm(mine, List.of(first), List.of()).andExpect(status().isOk());
    long before = sessionCount();

    // when: a second file says DRAFT for it, beside a brand-new session
    UUID newSession = UuidV7.generate();
    SessionExportRow reopen =
        ExportRowBuilder.row()
            .sessionId(oldSession)
            .performedOn(LocalDate.of(2026, 6, 1))
            .status("DRAFT")
            .build();
    SessionExportRow fresh =
        ExportRowBuilder.row().sessionId(newSession).performedOn(LocalDate.of(2026, 6, 3)).build();

    // then: BR-03's 422, and the file is all-or-nothing — the new session is not written either
    confirm(mine, List.of(reopen, fresh), List.of()).andExpect(status().isUnprocessableEntity());
    assertThat(sessionCount()).isEqualTo(before);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, oldSession))
        .isEqualTo("COMPLETED");
  }

  @Test
  void should_storeTheMappedSet_when_confirmingThePreview() throws Exception {
    // Given: an unfamiliar CSV and an explicit map in the file's own header spelling.
    String csv = "Day, Lift, Kilos, Times\n2026-09-28,Back Squat,60,8\n";
    String mapping =
        """
        {"Day":"performed_on"," Lift":"exercise_name"," Kilos":"weight_kg"," Times":"reps"}
        """;
    String preview =
        mockMvc
            .perform(
                multipart("/api/v1/import/sessions")
                    .file(
                        new MockMultipartFile(
                            "file",
                            "generic.csv",
                            "text/csv",
                            csv.getBytes(StandardCharsets.UTF_8)))
                    .file(
                        new MockMultipartFile(
                            "columnMap",
                            "",
                            MediaType.APPLICATION_JSON_VALUE,
                            mapping.getBytes(StandardCharsets.UTF_8)))
                    .with(authentication(token(mine))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.needsColumnMap").value(false))
            .andExpect(jsonPath("$.rowCount").value(1))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(sessionCount()).isZero();
    List<SessionExportRow> rows =
        mapper
            .readerForListOf(SessionExportRow.class)
            .readValue(mapper.readTree(preview).get("rows"));

    // When
    confirm(mine, rows, List.of(new NameDecision("Back Squat", NameAction.LINK, squatId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1));

    // Then
    assertThat(
            jdbc.queryForMap(
                """
        SELECT w.performed_on, w.status, e.exercise_id, s.weight_kg, s.reps::integer AS reps
        FROM workout_sessions w
        JOIN session_exercises e ON e.session_id = w.id
        JOIN exercise_sets s ON s.session_exercise_id = e.id
        WHERE w.user_id = ?
        """,
                mine))
        .containsEntry("performed_on", java.sql.Date.valueOf("2026-09-28"))
        .containsEntry("status", "COMPLETED")
        .containsEntry("exercise_id", squatId)
        .containsEntry("weight_kg", new BigDecimal("60.00"))
        .containsEntry("reps", 8);
  }

  @Test
  void should_storePerSideTrue_when_aStrongRowIsLinkedToADumbbellExercise() throws Exception {
    // Given: a Strong export has no sidedness column.
    UUID dumbbell = fixture.exercise("Dumbbell Import Press");
    jdbc.update("UPDATE exercises SET equipment = 'dumbbell' WHERE id = ?", dumbbell);
    String csv =
        """
        Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Distance,Seconds,Notes,Workout Notes,RPE
        2025-06-30 19:56:12,Push Day,1h 9m,Press (Dumbbell),1,20,8,0,0,,,0
        """;
    String preview =
        mockMvc
            .perform(
                multipart("/api/v1/import/sessions")
                    .file(
                        new MockMultipartFile(
                            "file",
                            "strong.csv",
                            "text/csv",
                            csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .with(authentication(token(mine))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<SessionExportRow> rows =
        mapper
            .readerForListOf(SessionExportRow.class)
            .readValue(mapper.readTree(preview).get("rows"));

    // When
    confirm(mine, rows, List.of(new NameDecision("Press (Dumbbell)", NameAction.LINK, dumbbell)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1));

    // Then
    assertThat(
            jdbc.queryForList(
                """
        SELECT s.per_side FROM exercise_sets s
        JOIN session_exercises e ON e.id = s.session_exercise_id
        WHERE e.exercise_id = ?
        """,
                Boolean.class,
                dumbbell))
        .containsExactly(true);
  }

  @Test
  void should_writeTwoSessions_whenAStrongExportHoldsTwoWorkoutsOnOneDay() throws Exception {
    // Given: the preview of the fixture, whose rows the screen sends back untouched
    String preview =
        mockMvc
            .perform(
                multipart("/api/v1/import/sessions")
                    .file(
                        new MockMultipartFile(
                            "file",
                            "strong.csv",
                            "text/csv",
                            getClass()
                                .getResourceAsStream("/fixtures/strong-export.csv")
                                .readAllBytes()))
                    .file(
                        new MockMultipartFile(
                            "timeZone", "", "text/plain", "Europe/Istanbul".getBytes()))
                    .file(new MockMultipartFile("weightUnit", "", "text/plain", "LB".getBytes()))
                    .with(authentication(token(mine))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String body =
        "{\"rows\":"
            + mapper.readTree(preview).get("rows")
            + ",\"decisions\":[{\"name\":\"Bench Press (Barbell)\",\"action\":\"CREATE\"},"
            + "{\"name\":\"Treadmill\",\"action\":\"CREATE\"}]}";

    // When
    mockMvc
        .perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(authentication(token(mine))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(2));

    // Then: the morning run did not fold into the evening session, and the stored values are
    // kilograms in the wall-clock zone the file was read in
    assertThat(sessionCount()).isEqualTo(2);
    assertThat(
            jdbc.queryForList(
                "SELECT duration_seconds FROM workout_sessions WHERE user_id = ? ORDER BY started_at",
                Integer.class,
                mine))
        .containsExactly(1800, 4140);
    assertThat(
            jdbc.queryForList(
                """
                SELECT s.weight_kg FROM exercise_sets s
                JOIN session_exercises e ON e.id = s.session_exercise_id
                JOIN workout_sessions w ON w.id = e.session_id
                WHERE w.user_id = ? AND s.weight_kg IS NOT NULL ORDER BY s.weight_kg
                """,
                BigDecimal.class,
                mine))
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(
            new BigDecimal("20.41"),
            new BigDecimal("43.09"),
            new BigDecimal("43.09"),
            new BigDecimal("61.23"));
  }

  @Test
  void should_keepExerciseOrderAndNotes_when_aForeignWorkoutRepeatsAnExercise() throws Exception {
    // Given: preview rows are the payload the screen later confirms.
    String preview =
        mockMvc
            .perform(
                multipart("/api/v1/import/sessions")
                    .file(
                        new MockMultipartFile(
                            "file",
                            "strong.csv",
                            "text/csv",
                            getClass()
                                .getResourceAsStream("/fixtures/strong-repeated-exercises.csv")
                                .readAllBytes()))
                    .with(authentication(token(mine))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<SessionExportRow> rows =
        mapper
            .readerForListOf(SessionExportRow.class)
            .readValue(mapper.readTree(preview).get("rows"));

    // When
    confirm(
            mine,
            rows,
            List.of(
                new NameDecision("Bench", NameAction.CREATE, null),
                new NameDecision("Row", NameAction.CREATE, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created").value(1));

    // Then
    assertThat(
            jdbc.queryForList(
                """
        SELECT x.name || ':' || e.note FROM session_exercises e
        JOIN exercises x ON x.id = e.exercise_id
        JOIN workout_sessions w ON w.id = e.session_id
        WHERE w.user_id = ? AND e.deleted_at IS NULL ORDER BY e.order_index
        """,
                String.class,
                mine))
        .containsExactly("Bench:first bench", "Row:row note", "Bench:second bench");
    assertThat(
            jdbc.queryForList(
                """
        SELECT s.set_index FROM exercise_sets s
        JOIN session_exercises e ON e.id = s.session_exercise_id
        JOIN workout_sessions w ON w.id = e.session_id
        WHERE w.user_id = ? AND s.deleted_at IS NULL ORDER BY e.order_index, s.set_index
        """,
                Short.class,
                mine))
        .containsExactly((short) 0, (short) 1, (short) 0, (short) 0);
  }

  private org.springframework.test.web.servlet.ResultActions confirm(
      UUID userId, List<SessionExportRow> rows, List<NameDecision> decisions) throws Exception {
    return mockMvc.perform(
        post(ENDPOINT)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new ImportConfirmRequest(rows, decisions)))
            .with(authentication(token(userId))));
  }

  private SessionExportRow set(UUID sessionId, short setIndex, String weightKg) {
    return ExportRowFixture.loggedSet(
        sessionId, null, null, squatId, "Back Squat", (short) 0, setIndex, (short) 5, weightKg);
  }

  private SessionExportRow unresolved(UUID sessionId, String name, short setIndex) {
    return ExportRowFixture.loggedSet(
        sessionId, null, null, null, name, (short) 0, setIndex, (short) 5, "40.0");
  }

  private UsernamePasswordAuthenticationToken token(UUID userId) {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "importer-" + userId + "@example.com", Role.USER), null, List.of());
  }

  private UUID owner(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT user_id FROM workout_sessions WHERE id = ?", UUID.class, sessionId);
  }

  private long sessionCount() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM workout_sessions WHERE user_id = ? AND deleted_at IS NULL",
        Long.class,
        mine);
  }

  private long liveSets(UUID sessionId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM exercise_sets s
        JOIN session_exercises e ON e.id = s.session_exercise_id
        WHERE e.session_id = ? AND s.deleted_at IS NULL AND e.deleted_at IS NULL
        """,
        Long.class,
        sessionId);
  }

  private List<UUID> exerciseIdsOf(UUID sessionId) {
    return jdbc.queryForList(
        "SELECT exercise_id FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL",
        UUID.class,
        sessionId);
  }
}
