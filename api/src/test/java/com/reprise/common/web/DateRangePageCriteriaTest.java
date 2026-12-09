package com.reprise.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class DateRangePageCriteriaTest {

  @Test
  void should_bindEveryKnownParameter_when_valuesAreValid() {
    // Given
    Map<String, String[]> parameters =
        Map.of(
            "from", new String[] {"2026-01-01"},
            "to", new String[] {"2026-09-22"},
            "cursor", new String[] {"opaque"},
            "limit", new String[] {"25"});

    // When
    DateRangePageCriteria criteria = DateRangePageCriteria.from(parameters);

    // Then
    assertThat(criteria.from()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(criteria.to()).isEqualTo(LocalDate.of(2026, 9, 22));
    assertThat(criteria.cursor()).isEqualTo("opaque");
    assertThat(criteria.limit()).isEqualTo(25);
  }

  @Test
  void should_rejectUnknownParameter_when_filterNameIsMisspelt() {
    // Given/When/Then
    assertThatThrownBy(
            () -> DateRangePageCriteria.from(Map.of("form", new String[] {"2026-01-01"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Unknown query parameter: form");
  }

  @Test
  void should_rejectRepeatedParameter_when_valueIsAmbiguous() {
    // Given/When/Then
    assertThatThrownBy(
            () ->
                DateRangePageCriteria.from(
                    Map.of("from", new String[] {"2026-01-01", "2026-02-01"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Parameter must not be repeated: from");
  }

  @Test
  void should_rejectMalformedDate_when_fromIsNotIso8601() {
    // Given/When/Then
    assertThatThrownBy(
            () -> DateRangePageCriteria.from(Map.of("from", new String[] {"22-09-2026"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must be a valid date (yyyy-MM-dd)");
  }

  @Test
  void should_rejectRange_when_toIsBeforeFrom() {
    // Given/When/Then
    assertThatThrownBy(
            () ->
                DateRangePageCriteria.from(
                    Map.of(
                        "from", new String[] {"2026-09-22"},
                        "to", new String[] {"2026-09-21"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must not be after to");
  }

  @Test
  void should_rejectMalformedLimit_when_limitIsNotANumber() {
    // Given/When/Then
    assertThatThrownBy(() -> DateRangePageCriteria.from(Map.of("limit", new String[] {"abc"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("limit must be a number");
  }
}
