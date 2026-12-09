package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SessionExportRow;

class TrainingContextFormatterTest {

  @Test
  void should_formatDistanceAndDuration_when_setIsCardio() {
    // Given: a completed cardio set with no weight or reps
    SessionExportRow set = set(null, null, null, 1800, "5.00");

    // When
    String text = TrainingContextFormatter.formatSet(set);

    // Then
    assertThat(text).isEqualTo("5 km in 30:00");
  }

  @Test
  void should_formatSeconds_when_setIsAShortHold() {
    // Given: a timed hold of under a minute
    SessionExportRow set = set(null, null, null, 45, null);

    // When / Then
    assertThat(TrainingContextFormatter.formatSet(set)).isEqualTo("45 s");
  }

  @Test
  void should_useTheRepsLabel_when_repsAreNotNumeric() {
    // Given: a weighted set logged with a label such as "AMRAP" instead of a count
    SessionExportRow set = set(null, "AMRAP", "20", null, null);

    // When / Then
    assertThat(TrainingContextFormatter.formatSet(set)).isEqualTo("20 kg × AMRAP");
  }

  @Test
  void should_keepWeightTimesReps_when_setIsStrength() {
    // Given: an ordinary strength set
    SessionExportRow set = set((short) 8, null, "40.0", null, null);

    // When / Then
    assertThat(TrainingContextFormatter.formatSet(set)).isEqualTo("40 kg × 8");
  }

  @Test
  void should_keepOneSetReadable_when_itCarriesBothLoadAndDistance() {
    // Given: a weighted carry, which sets both a load and a distance
    SessionExportRow set = set(null, null, "20", null, "0.05");

    // When / Then: the separator is not the comma that separates sets
    assertThat(TrainingContextFormatter.formatSet(set)).isEqualTo("20 kg \u00b7 0.05 km");
  }

  private static SessionExportRow set(
      Short reps, String repsLabel, String weightKg, Integer durationSeconds, String distanceKm) {
    return new SessionExportRow(
        UUID.randomUUID(),
        null,
        LocalDate.of(2026, 9, 10),
        null,
        "COMPLETED",
        null,
        null,
        null,
        null,
        null,
        UUID.randomUUID(),
        (short) 0,
        UUID.randomUUID(),
        "Row",
        "CARDIO",
        false,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        UUID.randomUUID(),
        (short) 0,
        "WORKING",
        reps,
        repsLabel,
        weightKg == null ? null : new BigDecimal(weightKg),
        false,
        durationSeconds,
        distanceKm == null ? null : new BigDecimal(distanceKm),
        null,
        null,
        null,
        null,
        true,
        null);
  }
}
