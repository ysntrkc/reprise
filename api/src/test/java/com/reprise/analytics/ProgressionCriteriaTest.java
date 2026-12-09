package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class ProgressionCriteriaTest {

  private static final String EXERCISE = "018f5b10-0000-7000-8000-00000000000a";

  private static Map<String, String[]> params(String... nameThenValue) {
    Map<String, String[]> map = new HashMap<>();
    for (int i = 0; i < nameThenValue.length; i += 2) {
      map.put(nameThenValue[i], new String[] {nameThenValue[i + 1]});
    }
    return map;
  }

  @Test
  void should_refuse_when_exerciseIdIsMissing() {
    // given, when, then
    assertThatThrownBy(() -> ProgressionCriteria.from(params("metric", "TOP_SET_WEIGHT")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("exerciseId");
  }

  @Test
  void should_refuse_when_metricIsMissing() {
    // given, when, then
    assertThatThrownBy(() -> ProgressionCriteria.from(params("exerciseId", EXERCISE)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("metric");
  }

  @Test
  void should_refuse_when_anUnknownParameterIsPresent() {
    // given
    Map<String, String[]> unknown =
        params("exerciseId", EXERCISE, "metric", "TOP_SET_WEIGHT", "exersiceId", EXERCISE);

    // when, then
    assertThatThrownBy(() -> ProgressionCriteria.from(unknown))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown query parameter");
  }

  @Test
  void should_refuse_when_aParameterIsRepeated() {
    // given
    Map<String, String[]> repeated = new HashMap<>();
    repeated.put("exerciseId", new String[] {EXERCISE, EXERCISE});
    repeated.put("metric", new String[] {"TOP_SET_WEIGHT"});

    // when, then
    assertThatThrownBy(() -> ProgressionCriteria.from(repeated))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must not be repeated");
  }

  @Test
  void should_refuse_when_exerciseIdIsNotAValidUuid() {
    // given, when, then
    assertThatThrownBy(
            () ->
                ProgressionCriteria.from(
                    params("exerciseId", "not-a-uuid", "metric", "TOP_SET_WEIGHT")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("UUID");
  }

  @Test
  void should_refuse_when_metricIsUnknown() {
    // given, when, then
    assertThatThrownBy(
            () ->
                ProgressionCriteria.from(params("exerciseId", EXERCISE, "metric", "NOT_A_METRIC")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("metric");
  }

  @Test
  void should_refuse_when_fromIsNotAValidDate() {
    // given, when, then
    assertThatThrownBy(
            () ->
                ProgressionCriteria.from(
                    params(
                        "exerciseId", EXERCISE,
                        "metric", "TOP_SET_WEIGHT",
                        "from", "not-a-date")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("from")
        .hasMessageContaining("valid date");
  }

  @Test
  void should_refuse_when_toIsNotAValidDate() {
    // given, when, then
    assertThatThrownBy(
            () ->
                ProgressionCriteria.from(
                    params(
                        "exerciseId", EXERCISE,
                        "metric", "TOP_SET_WEIGHT",
                        "to", "2026-13-40")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("to")
        .hasMessageContaining("valid date");
  }

  @Test
  void should_refuse_when_fromIsAfterTo() {
    // given
    Map<String, String[]> inverted =
        params(
            "exerciseId", EXERCISE,
            "metric", "TOP_SET_WEIGHT",
            "from", "2026-08-10",
            "to", "2026-01-01");

    // when, then
    assertThatThrownBy(() -> ProgressionCriteria.from(inverted))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_bindAllFourParameters_when_theRequestIsWellFormed() {
    // given
    Map<String, String[]> wellFormed =
        params(
            "exerciseId", EXERCISE,
            "metric", "TOP_SET_WEIGHT",
            "from", "2026-01-01",
            "to", "2026-08-10");

    // when
    ProgressionCriteria criteria = ProgressionCriteria.from(wellFormed);

    // then
    assertThat(criteria.exerciseId()).isEqualTo(UUID.fromString(EXERCISE));
    assertThat(criteria.metric()).isEqualTo(MetricType.TOP_SET_WEIGHT);
    assertThat(criteria.from()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(criteria.to()).isEqualTo(LocalDate.of(2026, 8, 10));
  }

  @Test
  void should_bindWithNullDates_when_fromAndToAreAbsent() {
    // given, when
    ProgressionCriteria criteria =
        ProgressionCriteria.from(params("exerciseId", EXERCISE, "metric", "DURATION"));

    // then
    assertThat(criteria.from()).isNull();
    assertThat(criteria.to()).isNull();
  }
}
