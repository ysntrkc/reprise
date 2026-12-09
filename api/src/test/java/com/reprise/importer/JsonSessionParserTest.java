package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.ExportProfile;
import com.reprise.export.writer.SessionJsonRenderer;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.session.dto.response.SessionExportRow;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class JsonSessionParserTest {

  private final JsonSessionParser parser = new JsonSessionParser(new ObjectMapper());

  @Test
  void should_readBackExactlyWhatTheWriterWrote() {
    // Given: every component populated, through the real writer
    SessionExportRow row = ExportRowFixture.fullRow("a note with \"quotes\" and a comma, too");

    // When
    ParsedFile parsed = parse(writeJson(List.of(row)));

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.detected().foreign()).isFalse();
    assertThat(parsed.detected().profile()).isEqualTo(ExportProfile.FULL);
    assertThat(parsed.rows()).containsExactly(row);
  }

  @Test
  void should_readBackThePerSetPlan_when_theWriterWroteOne() {
    // Given: a strength row whose session froze a pyramid plan
    SessionExportRow row =
        ExportRowFixture.withTargetSetReps(ExportRowFixture.fullRow("n"), "12", "10", "8");

    // When
    ParsedFile parsed = parse(writeJson(List.of(row)));

    // Then: the array survives the round trip (records compare arrays by reference)
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.detected().ignoredColumns()).doesNotContain("targetSetReps");
    assertThat(parsed.detected().mappedColumns()).contains("targetSetReps");
    assertThat(parsed.rows())
        .singleElement()
        .satisfies(
            read -> {
              assertThat(read.targetSetReps()).containsExactly("12", "10", "8");
              assertThat(read.setNote()).isEqualTo(row.setNote());
            });
  }

  @Test
  void should_giveEverySetRowThePlan_when_theExerciseHasSeveralSets() {
    // Given
    String json =
        """
        {"schemaVersion":1,"profile":"FULL","sessions":[
          {"performed_on":"2026-06-02","exercises":[{"exercise_name":"Bench",
             "targetSetReps":["8-10","6-8"],"sets":[{"set_index":0},{"set_index":1}]}]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then
    assertThat(parsed.rows())
        .hasSize(2)
        .allSatisfy(read -> assertThat(read.targetSetReps()).containsExactly("8-10", "6-8"));
  }

  @Test
  void should_reportAMalformedPlan_andImportTheRowWithoutIt() {
    // Given: hand-edited files -- a string instead of a list, and a list holding a blank
    String json =
        """
        {"schemaVersion":1,"profile":"FULL","sessions":[
          {"performed_on":"2026-06-02","exercises":[
            {"exercise_name":"Bench","targetSetReps":"12/10/8","sets":[{"reps":"5"}]},
            {"exercise_name":"Row","targetSetReps":["12"," "],"sets":[{"reps":"5"}]}]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then: a plan that cannot be read is reported and dropped; the sets still arrive
    assertThat(parsed.problems()).extracting(problem -> problem.line()).containsExactly(1, 2);
    assertThat(parsed.problems())
        .allSatisfy(p -> assertThat(p.message()).contains("targetSetReps"));
    assertThat(parsed.rows())
        .hasSize(2)
        .allSatisfy(
            read -> {
              assertThat(read.targetSetReps()).isNull();
              assertThat(read.reps()).isEqualTo((short) 5);
            });
  }

  @Test
  void should_yieldOneRowWithNoExerciseOrSet_when_theSessionHasNoExercises() {
    // Given: the mirror of the writer's empty-exercise-list case
    String json =
        """
        {"schemaVersion":1,"profile":"FULL","exportedAt":"2026-09-18T12:00:00Z",
         "from":null,"to":null,
         "sessions":[{"session_id":"018f0000-0000-7000-8000-00000000000a",
                      "performed_on":"2026-06-02","status":"DRAFT","exercises":[]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then: the session survives the round trip even though nothing was logged in it
    assertThat(parsed.rows()).hasSize(1);
    SessionExportRow row = parsed.rows().get(0);
    assertThat(row.status()).isEqualTo("DRAFT");
    assertThat(row.sessionExerciseId()).isNull();
    assertThat(row.setId()).isNull();
    assertThat(row.reps()).isNull();
  }

  @Test
  void should_numberRowLinesByFlattenedPosition_when_sessionsNestExercisesAndSets() {
    // Given: session one has two sets, session two has no exercises
    String json =
        """
        {"schemaVersion":1,"profile":"FULL","sessions":[
          {"performed_on":"2026-06-02","exercises":[{"exercise_name":"Bench",
             "sets":[{"set_index":0},{"set_index":1}]}]},
          {"performed_on":"2026-06-03","exercises":[]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then
    assertThat(parsed.rows()).hasSize(3);
    assertThat(parsed.rowLines()).containsExactly(1, 2, 3);
  }

  @Test
  void should_yieldOneRowWithNoSet_when_theExerciseHasNoSets() {
    // Given
    String json =
        """
        {"schemaVersion":1,"profile":"FULL","sessions":[
          {"session_id":"018f0000-0000-7000-8000-00000000000a","performed_on":"2026-06-02",
           "exercises":[{"exercise_name":"Back Squat","order_index":"1","sets":[]}]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then
    assertThat(parsed.rows()).hasSize(1);
    assertThat(parsed.rows().get(0).exerciseName()).isEqualTo("Back Squat");
    assertThat(parsed.rows().get(0).setId()).isNull();
  }

  @Test
  void should_refuseASchemaVersionItDoesNotKnow_ratherThanParseHopefully() {
    // Given: a file from a later version of this application
    String json =
        """
        {"schemaVersion":2,"profile":"FULL","sessions":[]}
        """;

    // When/Then: the field exists precisely so a shape change is caught here
    assertThatThrownBy(() -> parse(json))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("schemaVersion");
  }

  @Test
  void should_refuseAJsonFileThatCarriesNoEnvelope() {
    // Given: valid JSON from somewhere else entirely
    String json =
        """
        [{"date":"2026-06-01","exercise":"Squat"}]
        """;

    // When/Then: there is no agreed shape for a foreign JSON file -- a foreign upload is CSV
    assertThatThrownBy(() -> parse(json)).isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_reportAnUnknownKeyAsIgnored_ratherThanFailing() {
    // Given: a hand-edited file carrying a field we do not have
    String json =
        """
        {"schemaVersion":1,"profile":"SUMMARY","sessions":[
          {"performed_on":"2026-06-02","mood":"good",
           "exercises":[{"exercise_name":"Squat","sets":[{"reps":"5","tempo":"3-1-1"}]}]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then
    assertThat(parsed.detected().ignoredColumns()).containsExactlyInAnyOrder("mood", "tempo");
    assertThat(parsed.detected().mappedColumns()).contains("performed_on", "exercise_name", "reps");
    assertThat(parsed.rows()).hasSize(1);
    assertThat(parsed.rows().get(0).reps()).isEqualTo((short) 5);
  }

  @Test
  void should_reportAnUnreadableValueAgainstItsRowPosition_andKeepTheRow() {
    // Given: two rows, the second holding a reps value that is not a number
    String json =
        """
        {"schemaVersion":1,"profile":"SUMMARY","sessions":[
          {"performed_on":"2026-06-02","exercises":[{"exercise_name":"Squat","sets":[
            {"reps":"5"},{"reps":"eight"}]}]}]}
        """;

    // When
    ParsedFile parsed = parse(json);

    // Then: a JSON file has no lines, so a problem names the row's position in the file
    assertThat(parsed.problems()).hasSize(1);
    assertThat(parsed.problems().get(0).line()).isEqualTo(2);
    assertThat(parsed.problems().get(0).message()).contains("reps");
    assertThat(parsed.rows()).hasSize(2);
    assertThat(parsed.rows().get(1).reps()).isNull();
  }

  @Test
  void should_readTheProfileTheEnvelopeDeclares() {
    // When
    ParsedFile parsed =
        parse(
            """
            {"schemaVersion":1,"profile":"SUMMARY","sessions":[]}
            """);

    // Then
    assertThat(parsed.detected().profile()).isEqualTo(ExportProfile.SUMMARY);
    assertThat(parsed.detected().foreign()).isFalse();
    assertThat(parsed.rows()).isEmpty();
  }

  private ParsedFile parse(String json) {
    return parser.parse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
  }

  private static String writeJson(List<SessionExportRow> rows) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new SessionJsonRenderer(
            Clock.fixed(Instant.parse("2026-09-18T12:00:00Z"), ZoneOffset.UTC),
            JsonMapper.builder().build())
        .write(rows, ExportProfile.FULL, out);
    return out.toString(StandardCharsets.UTF_8);
  }
}
