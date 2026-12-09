package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class LastValuesCriteriaTest {

  private static final String A = "018f5b10-0000-7000-8000-00000000000a";
  private static final String B = "018f5b10-0000-7000-8000-00000000000b";

  private static Map<String, String[]> params(String raw) {
    return Map.of("exerciseIds", new String[] {raw});
  }

  @Test
  void should_parseEveryId_when_theListIsCommaSeparated() {
    // given, when
    LastValuesCriteria criteria = LastValuesCriteria.from(params(A + "," + B));

    // then
    assertThat(criteria.exerciseIds()).containsExactly(UUID.fromString(A), UUID.fromString(B));
  }

  @Test
  void should_parseOneId_when_theListHasNoComma() {
    // given, when
    LastValuesCriteria criteria = LastValuesCriteria.from(params(A));

    // then
    assertThat(criteria.exerciseIds()).containsExactly(UUID.fromString(A));
  }

  @Test
  void should_refuse_when_theParameterIsAbsent() {
    // given, when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(Map.of()))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("exerciseIds");
  }

  @Test
  void should_refuse_when_theParameterIsBlank() {
    // given, when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(params("  ")))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuse_when_theParameterIsRepeated() {
    // given
    Map<String, String[]> repeated = Map.of("exerciseIds", new String[] {A, B});

    // when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(repeated))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must not be repeated");
  }

  @Test
  void should_refuse_when_aParameterIsUnknown() {
    // given
    Map<String, String[]> unknown =
        Map.of("exerciseIds", new String[] {A}, "exercisIds", new String[] {B});

    // when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(unknown))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown query parameter");
  }

  @Test
  void should_refuse_when_anEntryIsNotAUuid() {
    // given, when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(params(A + ",not-a-uuid")))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("valid UUID");
  }

  @Test
  void should_refuse_when_twoCommasLeaveAnEmptyEntry() {
    // given, when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(params(A + ",," + B)))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuse_when_theSameIdAppearsTwice() {
    // given, when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(params(A + "," + A)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must not be repeated");
  }

  @Test
  void should_acceptTwoHundred_when_thatIsTheBound() {
    // given
    String raw =
        IntStream.range(0, 200)
            .mapToObj(i -> String.format("018f5b10-0000-7000-8000-%012d", i))
            .collect(Collectors.joining(","));

    // when
    LastValuesCriteria criteria = LastValuesCriteria.from(params(raw));

    // then
    assertThat(criteria.exerciseIds()).hasSize(200);
  }

  @Test
  void should_refuse_when_thereAreMoreThanTwoHundred() {
    // given
    String raw =
        IntStream.range(0, 201)
            .mapToObj(i -> String.format("018f5b10-0000-7000-8000-%012d", i))
            .collect(Collectors.joining(","));

    // when, then
    assertThatThrownBy(() -> LastValuesCriteria.from(params(raw)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("200");
  }
}
