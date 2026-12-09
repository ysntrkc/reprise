package com.reprise.export.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.reprise.export.ExportProfile;
import com.reprise.session.dto.response.SessionExportRow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.StringNode;

class SessionJsonRendererTest {

  private final Clock clock = Clock.fixed(Instant.parse("2026-09-18T12:00:00Z"), ZoneOffset.UTC);

  /**
   * Stricter than production on purpose. {@code application.yml} sets {@code
   * default-property-inclusion: non_null}, which is a VALUE inclusion and leaves null map values
   * alone; this mapper suppresses null map content as well, so the tests below hold even if that
   * setting is ever widened. A bare {@code new ObjectMapper()} would see neither.
   */
  private final ObjectMapper objectMapper =
      JsonMapper.builder()
          .changeDefaultPropertyInclusion(
              inclusion ->
                  inclusion
                      .withValueInclusion(JsonInclude.Include.NON_NULL)
                      .withContentInclusion(JsonInclude.Include.NON_NULL))
          .build();

  private final SessionJsonRenderer renderer = new SessionJsonRenderer(clock, objectMapper);

  @Test
  void should_nestSetsUnderExercisesUnderSessions() {
    // Given: two sets of one exercise in one session, flat
    UUID sessionId = UUID.randomUUID();
    UUID exerciseId = UUID.randomUUID();
    List<SessionExportRow> rows =
        List.of(row(sessionId, exerciseId, (short) 1), row(sessionId, exerciseId, (short) 2));

    // When
    JsonNode node = readTree(write(rows));

    // Then: one session, one exercise, two sets
    assertThat(node.get("sessions")).hasSize(1);
    assertThat(node.get("sessions").get(0).get("exercises")).hasSize(1);
    assertThat(node.get("sessions").get(0).get("exercises").get(0).get("sets")).hasSize(2);
  }

  @Test
  void should_carryAnEmptyExerciseList_when_theSessionHasNone() {
    // Given: the edge the left joins exist for
    List<SessionExportRow> rows = List.of(row(UUID.randomUUID(), null, null));

    // When
    JsonNode node = readTree(write(rows));

    // Then: the session survives, with no exercises -- not dropped
    assertThat(node.get("sessions")).hasSize(1);
    assertThat(node.get("sessions").get(0).get("exercises")).isEmpty();
  }

  @Test
  void should_stampTheEnvelope() {
    // Given/When
    JsonNode node = readTree(write(List.of()));

    // Then
    assertThat(node.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(node.get("profile").asString()).isEqualTo("FULL");
    assertThat(node.get("exportedAt").asString()).isEqualTo("2026-09-18T12:00:00Z");
  }

  @Test
  void should_keepNullDateBounds_when_rowsAreEmptyAndMapperExcludesNulls() {
    // Given/When: a mapper that drops nulls, as production's does
    JsonNode node = readTree(write(List.of()));

    // Then: explicit JSON nulls, not missing properties
    assertAll(
        () -> assertThat(node.get("from")).isEqualTo(NullNode.getInstance()),
        () -> assertThat(node.get("to")).isEqualTo(NullNode.getInstance()));
  }

  @Test
  void should_keepEmptyOptionalFields_when_mapperExcludesNulls() {
    // Given: optional fields are null at all three levels
    SessionExportRow row = row(UUID.randomUUID(), UUID.randomUUID(), (short) 1);

    // When
    JsonNode session = readTree(write(List.of(row))).get("sessions").get(0);
    JsonNode exercise = session.get("exercises").get(0);
    JsonNode set = exercise.get("sets").get(0);

    // Then: ExportColumn.read normalizes nulls to empty strings, so NON_NULL loses no map keys
    assertAll(
        () -> assertThat(session.get("session_note")).isEqualTo(StringNode.valueOf("")),
        () -> assertThat(exercise.get("exercise_note")).isEqualTo(StringNode.valueOf("")),
        () -> assertThat(set.get("weight_kg")).isEqualTo(StringNode.valueOf("")));
  }

  @Test
  void should_notCloseTheGivenStream() {
    // Given: a stream that records whether it was closed -- the servlet response owns it, and
    // closing it here would close the response before the container is done with it
    NonClosingProbeStream probe = new NonClosingProbeStream();

    // When
    renderer.write(List.of(), ExportProfile.FULL, probe);

    // Then: the writer flushed and returned without ever calling close()
    assertThat(probe.closed).isFalse();
    assertThat(probe.toByteArray().length).isGreaterThan(0);
  }

  @Test
  void should_roundTripTurkishCharacters_asRawUtf8Bytes() {
    // Given: a session note a Turkish-speaking user would write, holding letters ASCII cannot
    // represent
    String note = "göğüs günü: sırt ağrısı yok, İyi geçti, çalışıldı";
    SessionExportRow turkishRow = row(UUID.randomUUID(), null, null, note);

    // When
    byte[] bytes = writeBytes(List.of(turkishRow));

    // Then: the raw bytes contain the UTF-8 encoding of the note verbatim -- this fails if the
    // writer ever encoded with a charset that is merely ASCII-compatible rather than UTF-8, even
    // though decoding the same bytes back with UTF_8 would still (wrongly) appear to pass
    byte[] expected = note.getBytes(StandardCharsets.UTF_8);
    assertThat(indexOf(bytes, expected)).isNotEqualTo(-1);
  }

  private String write(List<SessionExportRow> rows) {
    return new String(writeBytes(rows), StandardCharsets.UTF_8);
  }

  private byte[] writeBytes(List<SessionExportRow> rows) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    renderer.write(rows, ExportProfile.FULL, out);
    return out.toByteArray();
  }

  private JsonNode readTree(String json) {
    return objectMapper.readTree(json);
  }

  /** Naive subsequence search -- fine for a test-sized byte array. */
  private static int indexOf(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }

  private static SessionExportRow row(UUID sessionId, UUID sessionExerciseId, Short setIndex) {
    return row(sessionId, sessionExerciseId, setIndex, null);
  }

  /**
   * Built against {@code SessionExportRow}'s real, 38-component constructor -- session block, then
   * session exercise block, then set block. {@code routineId} (component 2) and {@code setNote}
   * (component 38, last) did not exist in this helper's original 36-component form.
   */
  private static SessionExportRow row(
      UUID sessionId, UUID sessionExerciseId, Short setIndex, String sessionNote) {
    return new SessionExportRow(
        sessionId, // sessionId
        null, // routineId
        LocalDate.of(2026, 6, 1), // performedOn
        null, // place
        "COMPLETED", // status
        null, // startedAt
        null, // completedAt
        null, // sessionDurationSeconds
        null, // perceivedEffort
        sessionNote, // sessionNote
        sessionExerciseId, // sessionExerciseId
        sessionExerciseId == null ? null : (short) 0, // orderIndex
        null, // exerciseId
        "Bench Press", // exerciseName
        "STRENGTH", // kind
        false, // bodyweight
        null, // supersetGroup
        null, // exerciseNote
        null, // targetSets
        null,
        null, // targetReps
        null, // targetWeightKg
        null, // targetDurationSeconds
        null, // targetRestSeconds
        setIndex == null ? null : UUID.randomUUID(), // setId
        setIndex, // setIndex
        "WORKING", // setType
        (short) 10, // reps
        null, // repsLabel
        null, // weightKg
        false, // perSide
        null, // setDurationSeconds
        null, // distanceKm
        null, // rpm
        null, // rir
        null, // rpe
        null, // restSeconds
        true, // completed
        null); // setNote
  }

  /** Records whether {@link #close()} was called, without actually closing the delegate. */
  private static final class NonClosingProbeStream extends ByteArrayOutputStream {
    private boolean closed;

    @Override
    public void close() throws IOException {
      closed = true;
    }
  }
}
