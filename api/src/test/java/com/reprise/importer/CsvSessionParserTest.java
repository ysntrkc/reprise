package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.export.ExportProfile;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.response.SessionExportRow;

class CsvSessionParserTest {

  private final CsvSessionParser parser = new CsvSessionParser(new ProfileDetector());

  @Test
  void should_shortenEachSampleValue_when_aGenericCellIsLong() {
    // Given: one cell far longer than a column picker can show
    String csv = "date,exercise,reps,mood\n2026-01-01,Squat,5," + "x".repeat(500) + "\n";

    // When
    ParsedFile parsed = parser.parse(csv);

    // Then: the preview carries a readable prefix, not the whole cell
    assertThat(parsed.columns())
        .filteredOn(column -> column.header().equals("mood"))
        .singleElement()
        .satisfies(
            column -> assertThat(column.samples()).containsExactly("x".repeat(80) + "\u2026"));
    assertThat(parsed.columns())
        .filteredOn(column -> column.header().equals("exercise"))
        .singleElement()
        .satisfies(column -> assertThat(column.samples()).containsExactly("Squat"));
  }

  @Test
  void should_readBackExactlyWhatTheWriterWrote() {
    // Given: the three shapes RFC 4180 escaping exists for, in one row
    SessionExportRow row =
        ExportRowFixture.fullRow("a note with a comma, a \"quote\" and\na newline");

    // When: through the real writer, then back
    ParsedFile parsed = parse(writeCsv(List.of(row), ExportProfile.FULL));

    // Then: the writer and the parser cannot disagree, because this is the writer's own output
    assertThat(parsed.detected().foreign()).isFalse();
    assertThat(parsed.detected().profile()).isEqualTo(ExportProfile.FULL);
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows()).containsExactly(row);
  }

  @Test
  void should_readABlankCellAsAbsent_notAsZeroOrEmpty() {
    // Given: a row whose optional fields are all null
    SessionExportRow row = ExportRowFixture.sparseRow();

    // When
    ParsedFile parsed = parse(writeCsv(List.of(row), ExportProfile.FULL));

    // Then: an empty weight_kg is a weight nobody recorded, not 0
    SessionExportRow back = parsed.rows().get(0);
    assertThat(back.weightKg()).isNull();
    assertThat(back.sessionNote()).isNull();
    assertThat(back.perceivedEffort()).isNull();
    assertThat(back).isEqualTo(row);
  }

  @Test
  void should_reportAMalformedCellAgainstItsLine_andKeepTheRestOfTheFile() {
    // Given: two of our own rows, the first with a reps cell that is not a number
    String header = "performed_on,exercise_name,reps";
    String csv = header + "\r\n2026-06-01,Squat,eight\r\n2026-06-02,Squat,5\r\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then: one problem naming line 2, and line 3 still arrives intact
    assertThat(parsed.problems()).hasSize(1);
    assertThat(parsed.problems().get(0).line()).isEqualTo(2);
    assertThat(parsed.problems().get(0).message()).contains("reps");
    assertThat(parsed.rows()).hasSize(2);
    assertThat(parsed.rows().get(0).reps()).isNull();
    assertThat(parsed.rows().get(0).exerciseName()).isEqualTo("Squat");
    assertThat(parsed.rows().get(1).reps()).isEqualTo((short) 5);
  }

  @Test
  void should_reportAnUnknownEnumSpelling_ratherThanLetTheColumnDefaultDecide() {
    // Given: a status another application spells its own way. Left unreported, the value is
    // dropped on the way to the writer and the column's DRAFT default takes over -- so a session
    // the user finished arrives as a draft, and nothing on the preview said so.
    String csv =
        "performed_on,exercise_name,reps,status,set_type\r\n2026-06-01,Squat,5,FINISHED,NORMAL\r\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then: both are named, against their line, and the row still arrives with everything else
    assertThat(parsed.problems()).hasSize(2);
    assertThat(parsed.problems().get(0).line()).isEqualTo(2);
    assertThat(parsed.problems())
        .extracting(ImportProblem::message)
        .anySatisfy(
            message ->
                assertThat(message)
                    .contains("status", "FINISHED", "DRAFT", "will be imported as completed"))
        .anySatisfy(message -> assertThat(message).contains("set_type", "NORMAL", "WORKING"));
    assertThat(parsed.rows()).hasSize(1);
    assertThat(parsed.rows().get(0).status()).isNull();
    assertThat(parsed.rows().get(0).exerciseName()).isEqualTo("Squat");
  }

  @Test
  void should_normaliseAKnownEnumSpelling_when_theFileShoutsOrWhispers() {
    // Given: our own values in the wrong case, which is not an error
    String csv = "performed_on,exercise_name,reps,status\r\n2026-06-01,Squat,5,completed\r\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows().get(0).status()).isEqualTo("COMPLETED");
  }

  @Test
  void should_skipARecordWhoseFieldCountDisagreesWithTheHeader() {
    // Given: a row with one field too many -- usually broken quoting, and aligning what is left
    // would attribute values to the wrong columns silently
    String csv =
        "performed_on,exercise_name,reps\r\n2026-06-01,Squat,5,stray\r\n2026-06-02,Squat,5\r\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then
    assertThat(parsed.problems()).hasSize(1);
    assertThat(parsed.problems().get(0).line()).isEqualTo(2);
    assertThat(parsed.rows()).hasSize(1);
    assertThat(parsed.rows().get(0).performedOn()).isEqualTo(LocalDate.parse("2026-06-02"));
  }

  @Test
  void should_countTheLineARecordStartsOn_when_anEarlierFieldSpansLines() {
    // Given: a quoted note containing two newlines, then a bad cell on the next record
    String csv =
        "performed_on,exercise_name,session_note,reps\r\n"
            + "2026-06-01,Squat,\"line one\nline two\nline three\",5\r\n"
            + "2026-06-02,Squat,fine,eight\r\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then: the problem names the line the broken RECORD starts on, which is 5, not 3
    assertThat(parsed.problems()).hasSize(1);
    assertThat(parsed.problems().get(0).line()).isEqualTo(5);
  }

  @Test
  void should_alignRowLinesWithRows_when_aMultiLineRecordAndASkippedRecordPrecede() {
    // Given: a note spanning lines 2-3, a two-cell record on line 4 (skipped), a valid one on 5
    String csv =
        "performed_on,exercise_name,set_index,reps,session_note\n"
            + "2026-09-30,Bench,0,5,\"first\nsecond\"\n"
            + "2026-09-30,Bench\n"
            + "2026-09-30,Bench,1,-1,\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then
    assertThat(parsed.rows()).hasSize(2);
    assertThat(parsed.problems()).singleElement().satisfies(p -> assertThat(p.line()).isEqualTo(4));
    assertThat(parsed.rowLines()).containsExactly(2, 5);
  }

  @Test
  void should_acceptAFileWrittenWithBareNewlinesAndAByteOrderMark() {
    // Given: what a spreadsheet or a Linux editor hands back
    String csv = "﻿performed_on,exercise_name,reps\n2026-06-01,Squat,5\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then: the BOM is not part of the first header's name
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows()).hasSize(1);
    assertThat(parsed.rows().get(0).performedOn()).isEqualTo(LocalDate.parse("2026-06-01"));
    assertThat(parsed.detected().ignoredColumns()).isEmpty();
  }

  @Test
  void should_parseAForeignFile_readingOnlyTheColumnsItUnderstands() throws Exception {
    // Given: an anonymised export from another logging app
    ParsedFile parsed;
    try (InputStream in = getClass().getResourceAsStream("/fixtures/foreign-sessions.csv")) {
      parsed = parser.parse(in);
    }

    // Then
    assertThat(parsed.detected().foreign()).isTrue();
    assertThat(parsed.detected().ignoredColumns()).containsExactly("Workout Name");
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows()).hasSize(4);

    SessionExportRow first = parsed.rows().get(0);
    assertThat(first.performedOn()).isEqualTo(LocalDate.parse("2026-06-01"));
    assertThat(first.exerciseName()).isEqualTo("Incline Bench Press");
    assertThat(first.setIndex()).isEqualTo((short) 1);
    assertThat(first.reps()).isEqualTo((short) 8);
    assertThat(first.weightKg()).isEqualByComparingTo(new BigDecimal("60"));
    assertThat(first.sessionNote()).isEqualTo("felt strong, back tight");
    assertThat(first.sessionId()).isNull();

    assertThat(parsed.rows().get(3).sessionNote()).isEqualTo("called it a \"deload\"");
  }

  @Test
  void should_readAForeignFileExactlyAsBefore_whenItIsNotStrongOrHevy() throws Exception {
    // Given / When
    ParsedFile parsed = parseFixture("foreign-sessions.csv", ISTANBUL_LB);

    // Then: no dialect, no file-level notice, weights untouched whatever unit the caller names
    assertThat(parsed.detected().dialect()).isEqualTo(Dialect.GENERIC);
    assertThat(parsed.notices()).isEmpty();
    assertThat(parsed.rows().get(0).weightKg()).isEqualByComparingTo(new BigDecimal("60"));
    assertThat(parsed.rows().get(0).startedAt()).isNull();
  }

  @Test
  void should_readAStrongExport_inTheCallersZoneAndUnit() throws Exception {
    // Given / When
    ParsedFile parsed = parseFixture("strong-export.csv", ISTANBUL_LB);

    // Then: seven records, one of them a rest timer
    assertThat(parsed.detected().dialect()).isEqualTo(Dialect.STRONG);
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows()).hasSize(6);
    assertThat(parsed.rowLines()).containsExactly(2, 3, 5, 6, 7, 8);

    SessionExportRow warmup = parsed.rows().get(0);
    assertThat(warmup.performedOn()).isEqualTo(LocalDate.parse("2025-06-30"));
    assertThat(warmup.startedAt()).isEqualTo(Instant.parse("2025-06-30T16:56:12Z"));
    assertThat(warmup.sessionDurationSeconds()).isEqualTo(4140);
    assertThat(warmup.sessionNote()).isEqualTo("Felt good, a bit tight");
    assertThat(warmup.exerciseName()).isEqualTo("Bench Press (Barbell)");
    assertThat(warmup.setType()).isEqualTo("WARMUP");
    assertThat(warmup.weightKg()).isEqualByComparingTo(new BigDecimal("20.41"));
    assertThat(warmup.reps()).isEqualTo((short) 10);
    assertThat(warmup.rpe()).isNull();

    SessionExportRow working = parsed.rows().get(1);
    assertThat(working.setType()).isEqualTo("WORKING");
    assertThat(working.exerciseNote()).isEqualTo("slow eccentric");
    assertThat(working.rpe()).isEqualByComparingTo(new BigDecimal("8"));
    assertThat(working.weightKg()).isEqualByComparingTo(new BigDecimal("61.23"));

    assertThat(parsed.rows().stream().map(SessionExportRow::setIndex).limit(4))
        .containsExactly((short) 1, (short) 2, (short) 3, (short) 4);
    assertThat(parsed.rows().get(2).setType()).isEqualTo("DROP");
    assertThat(parsed.rows().get(3).setType()).isEqualTo("FAILURE");

    SessionExportRow treadmill = parsed.rows().get(4);
    assertThat(treadmill.setIndex()).isEqualTo((short) 1);
    assertThat(treadmill.reps()).isNull();
    assertThat(treadmill.weightKg()).isNull();
    assertThat(treadmill.distanceKm()).isEqualByComparingTo(new BigDecimal("4.023"));
    assertThat(treadmill.setDurationSeconds()).isEqualTo(1800);

    assertThat(parsed.rows().get(5).startedAt()).isEqualTo(Instant.parse("2025-06-30T04:30:00Z"));
  }

  @Test
  void should_sayHowStrongWasRead_andCountTheRestTimers() throws Exception {
    // Given / When
    ParsedFile parsed = parseFixture("strong-export.csv", ISTANBUL_LB);

    // Then
    assertThat(parsed.notices())
        .extracting(ImportNotice::message)
        .containsExactly(
            "Strong does not record the unit; weights were read as lb. Change Settings →"
                + " Weights in and upload again if that is wrong.",
            "Strong distances follow the weight unit; they were read as miles.",
            "1 Rest Timer row was skipped.");
  }

  @Test
  void should_nameKilogramsInTheStrongNotice_whenTheUnitIsKg() throws Exception {
    // Given / When
    ParsedFile parsed =
        parseFixture("strong-export.csv", new ImportContext(ZoneOffset.UTC, WeightUnit.KG));

    // Then
    assertThat(parsed.notices().get(0).message())
        .isEqualTo(
            "Strong does not record the unit; weights were read as kg. Change Settings →"
                + " Weights in and upload again if that is wrong.");
    assertThat(parsed.notices().get(1).message()).contains("km");
    assertThat(parsed.rows().get(1).weightKg()).isEqualByComparingTo(new BigDecimal("135"));
  }

  @Test
  void should_readAHevyKilogramExport_withNoUnitNotice() throws Exception {
    // Given / When
    ParsedFile parsed = parseFixture("hevy-export-kg.csv", ISTANBUL_LB);

    // Then: the header, not the caller's unit, decides; and a Hevy file has nothing to warn about
    assertThat(parsed.detected().dialect()).isEqualTo(Dialect.HEVY);
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.notices()).isEmpty();
    assertThat(parsed.rows()).hasSize(6);

    SessionExportRow warmup = parsed.rows().get(0);
    assertThat(warmup.exerciseName()).isEqualTo("Bench Press (Barbell)");
    assertThat(warmup.startedAt()).isEqualTo(Instant.parse("2025-06-30T16:56:00Z"));
    assertThat(warmup.completedAt()).isEqualTo(Instant.parse("2025-06-30T18:05:00Z"));
    assertThat(warmup.sessionNote()).isEqualTo("Felt good, a bit tight");
    assertThat(warmup.exerciseNote()).isEqualTo("paused reps");
    assertThat(warmup.weightKg()).isEqualByComparingTo(new BigDecimal("40"));
    assertThat(parsed.rows().stream().map(SessionExportRow::setType).limit(4))
        .containsExactly("WARMUP", "WORKING", "DROP", "FAILURE");
    assertThat(parsed.rows().stream().map(SessionExportRow::setIndex).limit(4))
        .containsExactly((short) 1, (short) 2, (short) 3, (short) 4);
    assertThat(parsed.rows().get(1).rpe()).isEqualByComparingTo(new BigDecimal("8.5"));

    SessionExportRow treadmill = parsed.rows().get(4);
    assertThat(treadmill.weightKg()).isNull();
    assertThat(treadmill.reps()).isNull();
    assertThat(treadmill.distanceKm()).isEqualByComparingTo(new BigDecimal("2.5"));
    assertThat(treadmill.setDurationSeconds()).isEqualTo(1800);
  }

  @Test
  void should_convertAHevyPoundExport_whateverUnitTheCallerNamed() throws Exception {
    // Given / When
    ParsedFile parsed =
        parseFixture("hevy-export-lbs.csv", new ImportContext(ZoneOffset.UTC, WeightUnit.KG));

    // Then
    assertThat(parsed.rows().get(0).weightKg()).isEqualByComparingTo(new BigDecimal("61.23"));
    assertThat(parsed.rows().get(1).distanceKm()).isEqualByComparingTo(new BigDecimal("4.023"));
  }

  @Test
  void should_reportTheLine_when_aDialectDateNeverParses() {
    // Given
    String csv =
        "Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Distance,Seconds,Notes,Workout Notes,RPE\n"
            + "whenever,Push,1h,Squat,1,100,5,0,0,,,0\n";

    // When
    ParsedFile parsed = parse(csv);

    // Then
    assertThat(parsed.problems()).hasSize(1);
    assertThat(parsed.problems().get(0).line()).isEqualTo(2);
    assertThat(parsed.problems().get(0).message()).contains("performed_on");
    assertThat(parsed.rows()).hasSize(1);
  }

  private static final ImportContext ISTANBUL_LB =
      new ImportContext(ZoneId.of("Europe/Istanbul"), WeightUnit.LB);

  private ParsedFile parseFixture(String name, ImportContext context) throws Exception {
    try (InputStream in = getClass().getResourceAsStream("/fixtures/" + name)) {
      return parser.parse(in, context);
    }
  }

  @Test
  void should_returnNoRows_when_theFileHoldsOnlyAHeader() {
    // When
    ParsedFile parsed = parse("performed_on,exercise_name,reps\r\n");

    // Then
    assertThat(parsed.rows()).isEmpty();
    assertThat(parsed.problems()).isEmpty();
  }

  private ParsedFile parse(String csv) {
    return parser.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
  }

  private static String writeCsv(List<SessionExportRow> rows, ExportProfile profile) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new CsvEncoder().write(rows, profile.columns(), out);
    return out.toString(StandardCharsets.UTF_8);
  }
}
