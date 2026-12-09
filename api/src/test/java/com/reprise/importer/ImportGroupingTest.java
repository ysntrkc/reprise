package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.ExportRowBuilder;

class ImportGroupingTest {

  private static final LocalDate DAY = LocalDate.of(2025, 6, 30);

  @Test
  void should_keepTwoWorkoutsOnOneDayApart_when_theyStartedAtDifferentTimes() {
    // Given
    var morning =
        ExportRowBuilder.row().performedOn(DAY).startedAt(Instant.parse("2025-06-30T04:30:00Z"));
    var evening =
        ExportRowBuilder.row().performedOn(DAY).startedAt(Instant.parse("2025-06-30T16:56:00Z"));

    // When / Then
    assertThat(ImportGrouping.sessionKey(morning.build()))
        .isNotEqualTo(ImportGrouping.sessionKey(evening.build()));
  }

  @Test
  void should_groupByTheDay_when_aFileHasNoStartTime() {
    // Given: how a generic foreign file has always been grouped
    var first = ExportRowBuilder.row().performedOn(DAY).exerciseName("Squat").build();
    var second = ExportRowBuilder.row().performedOn(DAY).exerciseName("Row").build();

    // When / Then
    assertThat(ImportGrouping.sessionKey(first)).isEqualTo(ImportGrouping.sessionKey(second));
  }

  @Test
  void should_preferTheSessionId_overTheStartTime() {
    // Given
    UUID id = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
    var first = ExportRowBuilder.row().sessionId(id).performedOn(DAY).startedAt(Instant.EPOCH);
    var second =
        ExportRowBuilder.row()
            .sessionId(id)
            .performedOn(DAY)
            .startedAt(Instant.EPOCH.plusSeconds(5));

    // When / Then
    assertThat(ImportGrouping.sessionKey(first.build()))
        .isEqualTo(ImportGrouping.sessionKey(second.build()));
  }
}
