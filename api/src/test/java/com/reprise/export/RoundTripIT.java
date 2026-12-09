package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.importer.dto.response.ImportPreviewResponse;
import com.reprise.importer.dto.response.UnresolvedName;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * Where the two halves of this sub-project meet: export a file, import it back, export again, and
 * require the second file to be the first one byte for byte.
 *
 * <p>A column added to the writer and not to the parser fails this, which is the only thing that
 * keeps the halves from drifting apart once they ship. The seeded history covers the edges that
 * separate lossless from merely wide -- an empty session, an exercise with no sets, a set whose
 * optional columns are all null, a per-side weight, a note carrying a comma, a quote and a newline,
 * and an {@code order_index} that disagrees with insertion order.
 */
@Transactional
@AutoConfigureMockMvc
class RoundTripIT extends AbstractIntegrationTest {

  private static final String EXPORT = "/api/v1/export/sessions";
  private static final String PREVIEW = "/api/v1/import/sessions";
  private static final String CONFIRM = "/api/v1/import/sessions/confirm";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;

  private UUID userId;

  @BeforeEach
  void seedEveryEdge() {
    userId = fixture.user().id();
    UUID bench = fixture.exercise("Incline Bench Press");
    UUID carry = fixture.exercise("Farmer Carry");
    // A place, because the file carries a place's NAME and the import cannot turn a name back into
    // a row: names are deliberately not unique per owner (V16). What must not happen is the import
    // CLEARING the place it could not carry -- a restored backup would lose where every session
    // happened, and this file is the backup.
    UUID homeGym = fixture.place(userId, "Home Gym");

    // A full day. order_index 1 is inserted BEFORE order_index 0, so a reader that trusts
    // insertion order instead of the column produces a different file. The indices are dense and
    // zero-based because that is the only shape the session write path produces: both create and
    // replace renumber through SessionExerciseResolver.inDenseOrderWithSets, so a sparse index
    // could never survive any writer, let alone this one.
    fixture
        .session(userId, LocalDate.of(2026, 6, 1))
        .withPlace(homeGym)
        .withStartedAt(java.time.Instant.parse("2026-06-01T08:00:00Z"))
        .withCompletedAt(java.time.Instant.parse("2026-06-01T09:05:00Z"))
        .withDurationSeconds(3900)
        .withPerceivedEffort(7)
        .withNote("felt \"strong\", but shoulder ached\nnext time: lighter")
        // last: chk_sessions_completed refuses COMPLETED until completed_at is there
        .withStatus("COMPLETED")
        // every optional column of this set left null
        .withExercise(carry, 1, exercise -> exercise.withSet(0, 0, "40.0"))
        .withExercise(
            bench,
            0,
            exercise -> {
              exercise
                  .fullSet(0, 8, "60.0")
                  .withType("WARMUP")
                  .withRepsLabel("8-10")
                  .withPerSide(true)
                  .withRestSeconds(90)
                  .withRpe("8.5")
                  .withCompleted(true)
                  .withNote("per side, so a doubling bug changes a byte");
              return exercise;
            });

    // A session with nothing under it at all.
    fixture.session(userId, LocalDate.of(2026, 6, 2)).withStatus("DRAFT");

    // An exercise with no sets.
    fixture
        .session(userId, LocalDate.of(2026, 6, 3))
        .withStatus("DRAFT")
        .withExercise(bench, 0, exercise -> exercise);
  }

  @Test
  void should_produceAnIdenticalFile_when_aFullCsvExportIsImportedAndExportedAgain()
      throws Exception {
    // Given
    byte[] first = export(ExportFormat.CSV);
    // The place column has to carry something, or the comparison below proves nothing about it:
    // two files that both lost the place are byte-identical too.
    assertThat(new String(first, StandardCharsets.UTF_8)).contains("Home Gym");

    // When
    importAndConfirm(first, "sessions.csv");

    // Then: byte-identical. More columns is not the same as lossless, and only these edges tell
    // the two apart.
    assertThat(new String(export(ExportFormat.CSV), StandardCharsets.UTF_8))
        .isEqualTo(new String(first, StandardCharsets.UTF_8));
  }

  @Test
  void should_produceAnIdenticalFile_when_aFullJsonExportIsImportedAndExportedAgain()
      throws Exception {
    // Given
    byte[] first = export(ExportFormat.JSON);

    // When
    importAndConfirm(first, "sessions.json");

    // Then: everything but the envelope's generatedAt, which MUST differ -- it says when the file
    // was written, and two files written at different instants that agreed on it would be wrong.
    assertThat(sessions(export(ExportFormat.JSON))).isEqualTo(sessions(first));
  }

  @Test
  void should_notDuplicate_when_theSameFullFileIsImportedTwice() throws Exception {
    // Given: a file and the counts it describes
    byte[] file = export(ExportFormat.CSV);
    importAndConfirm(file, "sessions.csv");
    long sessions = count("workout_sessions");
    long exercises = count("session_exercises");
    long sets = count("exercise_sets");

    // When: the same file is confirmed a second time
    importAndConfirm(file, "sessions.csv");

    // Then: the ids in it made it idempotent
    assertThat(count("workout_sessions")).isEqualTo(sessions);
    assertThat(count("session_exercises")).isEqualTo(exercises);
    assertThat(count("exercise_sets")).isEqualTo(sets);
  }

  @Test
  void should_keepTheSessionsPlace_when_itsOwnFileIsImportedBack() throws Exception {
    // Given: the file carries a place NAME and no place id, and the import cannot turn a name back
    // into a row -- names are deliberately not unique per owner (V16).
    byte[] file = export(ExportFormat.CSV);

    // When: it is imported back over the session it came from, which takes the REPLACE path
    importAndConfirm(file, "sessions.csv");

    // Then: the place is still there. A replacement built from a file must not clear a column the
    // file could not express -- restoring a backup would otherwise lose where every session
    // happened. Asserted against the column rather than through the export, so it cannot be
    // satisfied by two files that both lost it.
    assertThat(
            jdbc.queryForObject(
                "SELECT p.name FROM workout_sessions s JOIN places p ON p.id = s.place_id"
                    + " WHERE s.user_id = ? AND s.performed_on = ?",
                String.class,
                userId,
                LocalDate.of(2026, 6, 1)))
        .isEqualTo("Home Gym");
  }

  @Test
  void should_resolveAFreeTextNameOnce_andBeStableAfterThat() throws Exception {
    // Given: a session exercise carrying only a free-text name, which the export writes with an
    // empty exercise_id
    fixture
        .session(userId, LocalDate.of(2026, 6, 4))
        .withExercise("Sled Push", 0, exercise -> exercise.withSet(0, 10, "80.0"));
    byte[] first = export(ExportFormat.CSV);

    // When: the caller answers CREATE for it
    importAndConfirm(first, "sessions.csv");
    byte[] second = export(ExportFormat.CSV);

    // Then: the file changed, and correctly so -- the name is now an exercise of the caller's and
    // the export says which one. This is the one edge that is deliberately not byte-stable.
    assertThat(second).isNotEqualTo(first);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercises WHERE owner_id = ? AND name = ?",
                Long.class,
                userId,
                "Sled Push"))
        .isEqualTo(1L);

    // And: it settles there. A second round trip of the resolved file changes nothing, so the
    // asymmetry is one-off rather than a file that drifts a little on every import.
    importAndConfirm(second, "sessions.csv");
    assertThat(export(ExportFormat.CSV)).isEqualTo(second);
  }

  private byte[] export(ExportFormat format) throws Exception {
    return mockMvc
        .perform(
            get(EXPORT)
                .param("format", format.name())
                .param("profile", "FULL")
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsByteArray();
  }

  /** The client's own two steps: upload, read what it would do, send the rows back. */
  private void importAndConfirm(byte[] file, String filename) throws Exception {
    String previewed =
        mockMvc
            .perform(
                multipart(PREVIEW)
                    .file(new MockMultipartFile("file", filename, "text/csv", file))
                    .with(authentication(token())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    ImportPreviewResponse preview = mapper.readValue(previewed, ImportPreviewResponse.class);
    assertThat(preview.problems()).isEmpty();
    var confirmed =
        mockMvc
            .perform(
                post(CONFIRM)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            new ImportConfirmRequest(preview.rows(), createEach(preview))))
                    .with(authentication(token())))
            .andReturn();
    // The body is in the message on purpose: a round trip that fails here fails for a REASON, and
    // a bare "expected 200 but was 400" sends the next reader back to the server log for it.
    assertThat(confirmed.getResponse().getStatus())
        .withFailMessage(
            "confirm refused the file: %s", confirmed.getResponse().getContentAsString())
        .isEqualTo(200);
  }

  /** Whatever the file names and the catalogue does not hold becomes the caller's own exercise. */
  private static List<NameDecision> createEach(ImportPreviewResponse preview) {
    return preview.unresolvedNames().stream()
        .map(UnresolvedName::name)
        .map(name -> new NameDecision(name, NameAction.CREATE, null))
        .toList();
  }

  /** The envelope minus {@code generatedAt}. */
  private String sessions(byte[] json) {
    return mapper.readTree(json).get("sessions").toString();
  }

  private long count(String table) {
    return jdbc.queryForObject(
        table.equals("workout_sessions")
            ? "SELECT count(*) FROM workout_sessions WHERE user_id = ? AND deleted_at IS NULL"
            : "SELECT count(*) FROM "
                + table
                + " t WHERE t.deleted_at IS NULL AND EXISTS ("
                + (table.equals("session_exercises")
                    ? "SELECT 1 FROM workout_sessions s WHERE s.id = t.session_id AND s.user_id = ?)"
                    : "SELECT 1 FROM session_exercises e JOIN workout_sessions s ON s.id ="
                        + " e.session_id WHERE e.id = t.session_exercise_id AND s.user_id = ?)"),
        Long.class,
        userId);
  }

  private UsernamePasswordAuthenticationToken token() {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "round-trip@example.com", Role.USER), null, List.of());
  }
}
