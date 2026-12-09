package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SessionExportRow;

class ExportColumnTest {

  private static final UUID SESSION_ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");

  @Test
  void should_renderNullAsEmpty_ratherThanTheWordNull() {
    // Given: an empty session -- every exercise and set column is null
    SessionExportRow row = rowWith(null, null);

    // When/Then
    assertThat(ExportColumn.SET_INDEX.read(row)).isEmpty();
    assertThat(ExportColumn.WEIGHT_KG.read(row)).isEmpty();
  }

  @Test
  void should_preserveScale_when_readingADecimal() {
    // Given: 62.50 kg was entered, and 62.5 is a different string
    SessionExportRow row = rowWith(new BigDecimal("62.50"), null);

    // When/Then: plain string, never scientific notation
    assertThat(ExportColumn.WEIGHT_KG.read(row)).isEqualTo("62.50");
  }

  @Test
  void should_renderInstantsAsIsoUtc() {
    // Given
    SessionExportRow row = rowWith(null, Instant.parse("2026-06-01T07:30:00Z"));

    // When/Then
    assertThat(ExportColumn.STARTED_AT.read(row)).isEqualTo("2026-06-01T07:30:00Z");
  }

  @Test
  void should_renderBooleansLowercase() {
    // Given/When/Then: the spelling is the assertion. A test that only passes null here stays
    // green while TRUE/FALSE or 1/0 is emitted instead, which is precisely what a consumer of the
    // file would break on -- and what this test is named for.
    assertThat(ExportColumn.PER_SIDE.read(rowWith(null, null, Boolean.TRUE))).isEqualTo("true");
    assertThat(ExportColumn.PER_SIDE.read(rowWith(null, null, Boolean.FALSE))).isEqualTo("false");
  }

  @Test
  void should_renderAnAbsentBooleanAsEmpty_ratherThanAsFalse() {
    // Given/When/Then: nobody wrote down whether the load was per side, which is not "no"
    assertThat(ExportColumn.PER_SIDE.read(rowWith(null, null, null))).isEmpty();
  }

  @Test
  void should_haveAHeaderForEveryColumn_andNoneBlank() {
    // Given/When/Then
    for (ExportColumn column : ExportColumn.values()) {
      assertThat(column.header()).isNotBlank();
    }
  }

  @Test
  void should_keepTheCsvColumnListUnchanged_when_sessionCarriesPerSetReps() {
    assertThat(ExportColumn.values())
        .hasSize(38)
        .hasSize(SessionExportRow.class.getRecordComponents().length - 1);
    assertThat(ExportColumn.values())
        .extracting(ExportColumn::header)
        .doesNotContain("target_set_reps");
  }

  @Test
  void should_exposeExactlyHeaderAndRead_onTheSharedColumnContract() {
    // Given/When
    Set<String> methods =
        Set.of(ColumnDefinition.class.getDeclaredMethods()).stream()
            .map(Method::getName)
            .collect(Collectors.toSet());

    // Then: example is session-template data, not part of the shared CSV contract
    assertThat(methods).containsExactlyInAnyOrder("header", "read");
  }

  @Test
  void should_implementTheSharedColumnContract() {
    // Given/When/Then
    assertThat(ColumnDefinition.class).isAssignableFrom(ExportColumn.class);
  }

  @Test
  void should_haveMeaningfulExamplesOnlyForSummaryColumns() {
    // Given
    Set<ExportColumn> summary = Set.copyOf(ExportProfile.SUMMARY.columns());

    // When/Then: the one empty example is intentional. RIR and RPE are alternative effort scales,
    // so showing both on one example set would make the generated template impossible to import.
    assertThat(summary)
        .filteredOn(column -> column != ExportColumn.RPE)
        .allSatisfy(column -> assertThat(column.example()).isNotBlank());
    assertThat(ExportColumn.RPE.example()).isNull();
    assertThat(Set.of(ExportColumn.values()))
        .filteredOn(column -> !summary.contains(column))
        .allSatisfy(column -> assertThat(column.example()).isEmpty());
  }

  @Test
  void should_keepTheTemplateExamplesBesideTheirHeaders() {
    // Given/When/Then
    assertThat(ExportColumn.PERFORMED_ON.example()).isEqualTo("2026-09-22");
    assertThat(ExportColumn.WEIGHT_KG.example()).isEqualTo("62.50");
    assertThat(ExportColumn.SESSION_NOTE.example()).isEqualTo("Felt strong");
  }

  /**
   * Built against {@code SessionExportRow}'s real, 39-component constructor -- session block, then
   * session exercise block, then set block, matching {@code ExportRowRepository}'s SELECT list.
   * Only {@code weightKg} and {@code startedAt} are given non-null values; every other component is
   * null.
   */
  private static SessionExportRow rowWith(BigDecimal weightKg, Instant startedAt) {
    return rowWith(weightKg, startedAt, null);
  }

  private static SessionExportRow rowWith(BigDecimal weightKg, Instant startedAt, Boolean perSide) {
    return new SessionExportRow(
        SESSION_ID, // sessionId
        null, // routineId
        LocalDate.of(2026, 6, 1), // performedOn
        null, // place
        "COMPLETED", // status
        startedAt, // startedAt
        null, // completedAt
        null, // sessionDurationSeconds
        null, // perceivedEffort
        null, // sessionNote
        null, // sessionExerciseId
        null, // orderIndex
        null, // exerciseId
        null, // exerciseName
        null, // kind
        null, // bodyweight
        null, // supersetGroup
        null, // exerciseNote
        null, // targetSets
        null, // targetReps
        null, // targetSetReps
        null, // targetWeightKg
        null, // targetDurationSeconds
        null, // targetRestSeconds
        null, // setId
        null, // setIndex
        null, // setType
        null, // reps
        null, // repsLabel
        weightKg, // weightKg
        perSide, // perSide
        null, // setDurationSeconds
        null, // distanceKm
        null, // rpm
        null, // rir
        null, // rpe
        null, // restSeconds
        null, // completed
        null); // setNote
  }
}
