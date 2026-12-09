package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RegionLabelsTest {

  @Test
  void should_labelEveryKnownRegion_when_itIsABodyRegionName() {
    // Given/When/Then: sided, unsided, multi-word and the OTHER special case
    assertThat(RegionLabels.label("KNEE_LEFT")).isEqualTo("Left knee");
    assertThat(RegionLabels.label("WRIST_HAND_RIGHT")).isEqualTo("Right wrist hand");
    assertThat(RegionLabels.label("LOWER_BACK")).isEqualTo("Lower back");
    assertThat(RegionLabels.label("OTHER")).isEqualTo("Other");
  }

  @Test
  void should_printTheStoredValueUnchanged_when_theRegionIsUnknown() {
    // Given/When/Then: a value outside the enum is shown as stored, never guessed at
    assertThat(RegionLabels.label("SPLEEN_LEFT")).isEqualTo("SPLEEN_LEFT");
    assertThat(RegionLabels.label("knee_left")).isEqualTo("knee_left");
  }

  @Test
  void should_printNothing_when_theRegionIsNull() {
    // Given/When/Then
    assertThat(RegionLabels.label(null)).isEmpty();
  }
}
