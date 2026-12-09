package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class ExportProfileTest {

  @Test
  void should_carryEveryColumn_when_profileIsFull() {
    // Given/When
    List<ExportColumn> columns = ExportProfile.FULL.columns();

    // Then: FULL is every column, in declaration order
    assertThat(columns).containsExactly(ExportColumn.values());
    assertThat(columns).hasSize(38);
  }

  @Test
  void should_carryFourteenReadableColumns_when_profileIsSummary() {
    // Given/When
    List<String> headers =
        ExportProfile.SUMMARY.columns().stream().map(ExportColumn::header).toList();

    // Then
    assertThat(headers)
        .containsExactly(
            "performed_on",
            "place",
            "exercise_name",
            "set_index",
            "set_type",
            "reps",
            "weight_kg",
            "per_side",
            "rir",
            "rpe",
            "set_duration_seconds",
            "distance_km",
            "is_completed",
            "session_note");
  }

  @Test
  void should_keepPerSide_when_profileIsSummary() {
    // Given/When/Then: without it a weight is ambiguous -- 40 kg per side and 40 kg total are
    // different sessions, and an abbreviation that produces a misreadable number is not worth
    // the narrower table.
    assertThat(ExportProfile.SUMMARY.columns()).contains(ExportColumn.PER_SIDE);
  }

  @Test
  void should_defaultToFull_when_noProfileIsGiven() {
    // Given/When/Then: someone exporting to keep a copy must not get a lossy file for not
    // knowing to ask for the other one.
    assertThat(ExportProfile.from(null)).isEqualTo(ExportProfile.FULL);
    assertThat(ExportProfile.from("")).isEqualTo(ExportProfile.FULL);
  }

  @Test
  void should_rejectAnUnknownProfile_ratherThanFallBack() {
    // Given/When/Then
    assertThatThrownBy(() -> ExportProfile.from("BRIEF"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("profile");
  }

  @Test
  void should_haveNoDuplicateHeaders_inEitherProfile() {
    // Given/When/Then: a CSV header cannot carry the same name twice. Three duration columns
    // exist -- the session's, the exercise's target and the set's -- and this is what stops
    // two of them being named the same by accident.
    for (ExportProfile profile : ExportProfile.values()) {
      List<String> headers = profile.columns().stream().map(ExportColumn::header).toList();
      assertThat(headers).doesNotHaveDuplicates();
    }
  }
}
