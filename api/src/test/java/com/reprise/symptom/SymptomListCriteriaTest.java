package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.reprise.exception.InvalidRequestException;

class SymptomListCriteriaTest {

  @Test
  void should_parseAllSixParameters_when_supplied() {
    SymptomListCriteria criteria =
        SymptomListCriteria.from(
            Map.of(
                "from",
                new String[] {"2026-09-01"},
                "to",
                new String[] {"2026-09-30"},
                "cursor",
                new String[] {"c1"},
                "limit",
                new String[] {"10"},
                "bodyRegion",
                new String[] {"KNEE_LEFT"},
                "minSeverity",
                new String[] {"5"}));
    assertThat(criteria.range().from()).isEqualTo(LocalDate.parse("2026-09-01"));
    assertThat(criteria.range().to()).isEqualTo(LocalDate.parse("2026-09-30"));
    assertThat(criteria.range().cursor()).isEqualTo("c1");
    assertThat(criteria.range().limit()).isEqualTo(10);
    assertThat(criteria.bodyRegion()).isEqualTo("KNEE_LEFT");
    assertThat(criteria.minSeverity()).isEqualTo((short) 5);
  }

  @Test
  void should_leaveFiltersAbsent_when_noParametersAreSupplied() {
    SymptomListCriteria criteria = SymptomListCriteria.from(Map.of());
    assertThat(criteria.bodyRegion()).isNull();
    assertThat(criteria.minSeverity()).isNull();
    assertThat(criteria.range().limit()).isZero();
  }

  @Test
  void should_refuseAnUnknownRegion_when_supplied() {
    assertThatThrownBy(() -> SymptomListCriteria.from(Map.of("bodyRegion", new String[] {"KNEE"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("bodyRegion must be one of the body regions");
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1", "11"})
  void should_refuseOutOfRangeSeverity_when_supplied(String value) {
    assertThatThrownBy(() -> SymptomListCriteria.from(Map.of("minSeverity", new String[] {value})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("minSeverity must be between 0 and 10");
  }

  @Test
  void should_refuseNonNumericSeverity_when_supplied() {
    assertThatThrownBy(() -> SymptomListCriteria.from(Map.of("minSeverity", new String[] {"high"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("minSeverity must be a whole number");
  }

  @Test
  void should_refuseRepeatedRegion_when_supplied() {
    assertThatThrownBy(
            () ->
                SymptomListCriteria.from(
                    Map.of("bodyRegion", new String[] {"KNEE_LEFT", "LOWER_BACK"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Parameter must not be repeated: bodyRegion");
  }

  @Test
  void should_refuseUnknownParameters_when_supplied() {
    assertThatThrownBy(() -> SymptomListCriteria.from(Map.of("severity", new String[] {"5"})))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuseAnInvertedRange_when_supplied() {
    assertThatThrownBy(
            () ->
                SymptomListCriteria.from(
                    Map.of("from", new String[] {"2026-09-30"}, "to", new String[] {"2026-09-01"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must not be after to");
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "10"})
  void should_acceptInclusiveSeverityBounds_when_supplied(String value) {
    assertThat(SymptomListCriteria.from(Map.of("minSeverity", new String[] {value})).minSeverity())
        .isEqualTo(Short.valueOf(value));
  }

  @Test
  void should_leaveBlankFiltersAbsent_when_supplied() {
    SymptomListCriteria criteria =
        SymptomListCriteria.from(
            Map.of("bodyRegion", new String[] {" "}, "minSeverity", new String[] {""}));
    assertThat(criteria.bodyRegion()).isNull();
    assertThat(criteria.minSeverity()).isNull();
  }
}
