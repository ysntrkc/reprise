package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ForeignDialectTest {

  private static final ImportContext ISTANBUL_KG =
      new ImportContext(ZoneId.of("Europe/Istanbul"), WeightUnit.KG);
  private static final ImportContext UTC_LB = new ImportContext(ZoneId.of("UTC"), WeightUnit.LB);

  @Test
  void should_splitAStrongDateIntoDayAndStart_inTheGivenZone() {
    // Given
    Map<String, String> raw = strong("date", "2020-12-30 18:51:52");

    // When
    Map<String, String> cells = ForeignDialect.rewrite(Dialect.STRONG, raw, ISTANBUL_KG);

    // Then: 18:51 in Istanbul (UTC+3) is 15:51 UTC, and the day is the local one
    assertThat(cells).containsEntry("performed_on", "2020-12-30");
    assertThat(cells).containsEntry("started_at", "2020-12-30T15:51:52Z");
  }

  @Test
  void should_keepTheLocalDay_when_theUtcInstantFallsOnTheNextOne() {
    // Given: 23:30 in Los Angeles is already tomorrow in UTC
    ImportContext zone = new ImportContext(ZoneId.of("America/Los_Angeles"), WeightUnit.KG);

    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("date", "2020-12-30 23:30:00"), zone);

    // Then
    assertThat(cells).containsEntry("performed_on", "2020-12-30");
    assertThat(cells).containsEntry("started_at", "2020-12-31T07:30:00Z");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "30 Jun 2025, 19:56|2025-06-30|2025-06-30T16:56:00Z",
        "Jun 30, 2025, 19:56|2025-06-30|2025-06-30T16:56:00Z",
        "5 Jun 2025, 07:05|2025-06-05|2025-06-05T04:05:00Z",
        "2025-06-30T19:56:00|2025-06-30|2025-06-30T16:56:00Z",
        "2025-06-30T16:56:00Z|2025-06-30|2025-06-30T16:56:00Z"
      })
  void should_readEveryDateSpellingTheAppsUse(String text, String day, String start) {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.HEVY, hevy("start_time", text), ISTANBUL_KG);

    // Then
    assertThat(cells).containsEntry("performed_on", day);
    assertThat(cells).containsEntry("started_at", start);
  }

  @Test
  void should_leaveADateThatNeverParsesRaw_soTheRowReportsItsLine() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("date", "last tuesday"), UTC_LB);

    // Then
    assertThat(cells).containsEntry("performed_on", "last tuesday");
    assertThat(cells).doesNotContainKey("started_at");
  }

  @Test
  void should_readTheHevyEndTimeAsTheCompletion() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(
            Dialect.HEVY,
            hevy("start_time", "30 Jun 2025, 19:56", "end_time", "30 Jun 2025, 21:05"),
            ISTANBUL_KG);

    // Then
    assertThat(cells).containsEntry("completed_at", "2025-06-30T18:05:00Z");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {"1h 9m|4140", "45m|2700", "2h|7200", "1h 0m 30s|3630", "90s|90"})
  void should_readAStrongDurationAsSeconds(String text, String seconds) {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("duration", text), UTC_LB);

    // Then
    assertThat(cells).containsEntry("session_duration_seconds", seconds);
  }

  @Test
  void should_leaveAnUnreadableDurationRaw() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("duration", "a while"), UTC_LB);

    // Then
    assertThat(cells).containsEntry("session_duration_seconds", "a while");
  }

  @ParameterizedTest
  @CsvSource({"W,WARMUP", "D,DROP", "F,FAILURE", "w,WARMUP", "3,WORKING", "12,WORKING"})
  void should_mapAStrongSetOrderToASetType(String order, String type) {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("set_order", order), UTC_LB);

    // Then
    assertThat(cells).containsEntry("set_type", type);
  }

  @Test
  void should_skipAStrongRestTimerRow_andNothingElse() {
    // When / Then
    assertThat(ForeignDialect.skips(Dialect.STRONG, strong("set_order", "Rest Timer"))).isTrue();
    assertThat(ForeignDialect.skips(Dialect.STRONG, strong("set_order", "1"))).isFalse();
    assertThat(ForeignDialect.skips(Dialect.HEVY, hevy("set_type", "normal"))).isFalse();
  }

  @Test
  void should_readAZeroAsAbsent_soACardioRowKeepsItsKind() {
    // Given: Strong writes 0 for every measure a set does not have
    Map<String, String> raw =
        strong("weight", "0", "reps", "0", "distance", "2.5", "seconds", "0", "rpe", "0");

    // When
    Map<String, String> cells = ForeignDialect.rewrite(Dialect.STRONG, raw, ISTANBUL_KG);

    // Then
    assertThat(cells).doesNotContainKeys("weight_kg", "reps", "set_duration_seconds", "rpe");
    assertThat(cells).containsEntry("distance_km", "2.500");
  }

  @Test
  void should_convertPoundsToKilograms_atTwoDecimals() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("weight", "135"), UTC_LB);

    // Then: 135 x 0.45359237 = 61.23496...
    assertThat(cells).containsEntry("weight_kg", "61.23");
  }

  @Test
  void should_convertMilesToKilometres_atThreeDecimals_whenStrongWeightsAreInPounds() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("distance", "2.5"), UTC_LB);

    // Then: 2.5 x 1.609344 = 4.02336
    assertThat(cells).containsEntry("distance_km", "4.023");
  }

  @Test
  void should_notConvertKilogramsAndKilometres_whenStrongWeightsAreInKilograms() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(
            Dialect.STRONG, strong("weight", "62.5", "distance", "5"), ISTANBUL_KG);

    // Then: same value, written at the stored scale
    assertThat(cells).containsEntry("weight_kg", "62.50");
    assertThat(cells).containsEntry("distance_km", "5.000");
  }

  @Test
  void should_roundKilogramsAndKilometresToTheStoredScale_likeConvertedOnes() {
    // Given: more decimals than the session write accepts (2 for weight, 3 for distance)
    Map<String, String> hevy =
        ForeignDialect.rewrite(
            Dialect.HEVY, hevy("weight_kg", "61.235", "distance_km", "5.0005"), UTC_LB);
    Map<String, String> strong =
        ForeignDialect.rewrite(
            Dialect.STRONG, strong("weight", "62.345", "distance", "4.0005"), ISTANBUL_KG);

    // Then: HALF_UP
    assertThat(hevy).containsEntry("weight_kg", "61.24").containsEntry("distance_km", "5.001");
    assertThat(strong).containsEntry("weight_kg", "62.35").containsEntry("distance_km", "4.001");
  }

  @ParameterizedTest
  @CsvSource({"0", "0m", "0h 0m", "0s"})
  void should_readAZeroStrongDurationAsAbsent(String text) {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("duration", text), UTC_LB);

    // Then
    assertThat(cells).doesNotContainKey("session_duration_seconds");
  }

  @Test
  void should_letAHevyHeaderOverrideTheUnit() {
    // Given: the context says kilograms, the file says pounds and miles
    Map<String, String> raw = hevy("weight_lbs", "135", "distance_miles", "2.5");

    // When
    Map<String, String> cells = ForeignDialect.rewrite(Dialect.HEVY, raw, ISTANBUL_KG);

    // Then
    assertThat(cells).containsEntry("weight_kg", "61.23");
    assertThat(cells).containsEntry("distance_km", "4.023");
  }

  @Test
  void should_notConvertAHevyKilogramFile_whateverTheContextSays() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.HEVY, hevy("weight_kg", "62.5", "distance_km", "5"), UTC_LB);

    // Then
    assertThat(cells).containsEntry("weight_kg", "62.50");
    assertThat(cells).containsEntry("distance_km", "5.000");
  }

  @Test
  void should_leaveAnUnreadableWeightRaw_soTheRowReportsIt() {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.STRONG, strong("weight", "heavy"), UTC_LB);

    // Then
    assertThat(cells).containsEntry("weight_kg", "heavy");
  }

  @Test
  void should_leaveAnAbsurdNumberRaw_whenExponentWouldStallConverter() {
    // Given: an enormous positive or negative exponent that would stall setScale or blow up memory
    Map<String, String> weightRow = strong("weight", "1e999999999");
    Map<String, String> distanceRow = strong("distance", "1e-999999999");

    // When / Then: weight with absurd positive exponent
    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () -> {
          Map<String, String> cells = ForeignDialect.rewrite(Dialect.STRONG, weightRow, UTC_LB);
          assertThat(cells).containsEntry("weight_kg", "1e999999999");
        });

    // When / Then: distance with absurd negative exponent
    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () -> {
          Map<String, String> cells = ForeignDialect.rewrite(Dialect.STRONG, distanceRow, UTC_LB);
          assertThat(cells).containsEntry("distance_km", "1e-999999999");
        });
  }

  @ParameterizedTest
  @CsvSource({"normal,WORKING", "warmup,WARMUP", "dropset,DROP", "failure,FAILURE"})
  void should_mapAHevySetType(String hevyType, String type) {
    // When
    Map<String, String> cells =
        ForeignDialect.rewrite(Dialect.HEVY, hevy("set_type", hevyType), UTC_LB);

    // Then
    assertThat(cells).containsEntry("set_type", type);
  }

  @Test
  void should_carryTheNamesNotesAndEffortOfEachDialect() {
    // When
    Map<String, String> strong =
        ForeignDialect.rewrite(
            Dialect.STRONG,
            strong(
                "exercise_name",
                "Squat",
                "notes",
                "slow",
                "workout_notes",
                "legs",
                "rpe",
                "8",
                "seconds",
                "60",
                "reps",
                "5"),
            UTC_LB);
    Map<String, String> hevy =
        ForeignDialect.rewrite(
            Dialect.HEVY,
            hevy(
                "exercise_title",
                "Squat",
                "exercise_notes",
                "slow",
                "description",
                "legs",
                "rpe",
                "8",
                "duration_seconds",
                "60",
                "reps",
                "5"),
            UTC_LB);

    // Then: the same canonical cells, whichever app wrote the file
    for (Map<String, String> cells : java.util.List.of(strong, hevy)) {
      assertThat(cells)
          .containsEntry("exercise_name", "Squat")
          .containsEntry("exercise_note", "slow")
          .containsEntry("session_note", "legs")
          .containsEntry("rpe", "8")
          .containsEntry("set_duration_seconds", "60")
          .containsEntry("reps", "5");
    }
  }

  @Test
  void should_handBackAGenericRowUntouched() {
    // Given
    Map<String, String> raw = Map.of("performed_on", "2026-06-01", "weight_kg", "60");

    // When / Then
    assertThat(ForeignDialect.rewrite(Dialect.GENERIC, raw, UTC_LB)).isEqualTo(raw);
  }

  @Test
  void should_keepRepeatedStrongExerciseBlocksSeparate_when_aWorkoutReturnsToAnExercise()
      throws Exception {
    // Given / When
    ParsedFile parsed =
        new CsvSessionParser(new ProfileDetector())
            .parse(
                getClass().getResourceAsStream("/fixtures/strong-repeated-exercises.csv"),
                ISTANBUL_KG);

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows())
        .extracting(row -> row.orderIndex())
        .containsExactly((short) 0, (short) 0, (short) 1, (short) 2);
    assertThat(parsed.rows())
        .extracting(row -> row.setIndex())
        .containsExactly((short) 1, (short) 2, (short) 1, (short) 1);
    assertThat(parsed.rows())
        .extracting(row -> row.exerciseNote())
        .containsExactly("first bench", "first bench", "row note", "second bench");
  }

  @Test
  void should_restartSetPositionsPerBlockAndWorkout_when_readingHevy() {
    // Given
    String csv =
        """
        title,start_time,end_time,exercise_title,exercise_notes,set_index,set_type,weight_kg,reps
        Push,2025-06-30 19:00:00,2025-06-30 20:00:00,Bench,first,0,normal,60,8
        Push,2025-06-30 19:00:00,2025-06-30 20:00:00,Bench,first,1,normal,60,6
        Push,2025-06-30 19:00:00,2025-06-30 20:00:00,Row,row,0,normal,40,8
        Push,2025-06-30 19:00:00,2025-06-30 20:00:00,Bench,second,0,normal,50,8
        Push,2025-07-01 19:00:00,2025-07-01 20:00:00,Bench,next day,0,normal,60,8
        """;

    // When
    ParsedFile parsed = new CsvSessionParser(new ProfileDetector()).parse(csv, ISTANBUL_KG);

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows())
        .extracting(row -> row.orderIndex())
        .containsExactly((short) 0, (short) 0, (short) 1, (short) 2, (short) 0);
    assertThat(parsed.rows())
        .extracting(row -> row.setIndex())
        .containsExactly((short) 1, (short) 2, (short) 1, (short) 1, (short) 1);
  }

  private static Map<String, String> strong(String... keyValues) {
    return cells(keyValues);
  }

  private static Map<String, String> hevy(String... keyValues) {
    return cells(keyValues);
  }

  private static Map<String, String> cells(String... keyValues) {
    Map<String, String> raw = new LinkedHashMap<>();
    for (int i = 0; i < keyValues.length; i += 2) {
      raw.put(keyValues[i], keyValues[i + 1]);
    }
    return raw;
  }
}
