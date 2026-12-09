package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.reprise.exception.InvalidRequestException;

class SummaryCriteriaTest {
  private static Map<String, String[]> params(String from, String to) {
    var result = new HashMap<String, String[]>();
    if (from != null) {
      result.put("from", new String[] {from});
    }
    if (to != null) {
      result.put("to", new String[] {to});
    }
    return result;
  }

  @ParameterizedTest
  @CsvSource(
      value = {
        "NULL,2026-01-01,from is required",
        "2026-01-01,NULL,to is required",
        "'',2026-01-01,from is required",
        "2026-01-01,'',to is required",
        "bad,2026-01-01,from must be a valid date (yyyy-MM-dd)",
        "2026-01-01,2026-13-01,to must be a valid date (yyyy-MM-dd)",
        "2026-01-02,2026-01-01,from must not be after to",
        "2026-01-01,2027-01-02,The range may cover at most 366 days"
      },
      nullValues = "NULL")
  void should_refuseInvalidRange_when_datesAreInvalid(String from, String to, String message) {
    // Given / When / Then
    assertThatThrownBy(() -> SummaryCriteria.from(params(from, to)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage(message);
  }

  @Test
  void should_refuseUnknownParameter_when_sent() {
    // Given
    var parameters = params("2026-01-01", "2026-01-01");
    parameters.put("exerciseId", new String[] {"anything"});
    // When / Then
    assertThatThrownBy(() -> SummaryCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Unknown query parameter: exerciseId");
  }

  @ParameterizedTest
  @CsvSource({"from", "to"})
  void should_refuseRepeatedParameter_when_sent(String name) {
    // Given
    var parameters = params("2026-01-01", "2026-01-01");
    parameters.put(name, new String[] {"2026-01-01", "2026-01-02"});
    // When / Then
    assertThatThrownBy(() -> SummaryCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Parameter must not be repeated: " + name);
  }

  @ParameterizedTest
  @CsvSource({"2026-01-01,2026-01-01", "2026-01-01,2027-01-01"})
  void should_acceptInclusiveBoundaries_when_rangeIsOneOr366Days(String from, String to) {
    // Given / When
    var criteria = SummaryCriteria.from(params(from, to));
    // Then
    assertThat(criteria.from()).isEqualTo(LocalDate.parse(from));
    assertThat(criteria.to()).isEqualTo(LocalDate.parse(to));
  }
}
