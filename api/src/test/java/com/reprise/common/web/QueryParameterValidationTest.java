package com.reprise.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class QueryParameterValidationTest {

  @Test
  void should_returnTheValue_when_parameterIsSentOnce() {
    // Given
    Map<String, String[]> parameters = Map.of("q", new String[] {"squat"});

    // When / Then
    assertThat(QueryParameterValidation.single(parameters, "q")).isEqualTo("squat");
  }

  @Test
  void should_returnNull_when_parameterIsAbsentBlankOrEmpty() {
    // Given
    Map<String, String[]> parameters =
        Map.of("blank", new String[] {"  "}, "empty", new String[] {});

    // When / Then
    assertThat(QueryParameterValidation.single(parameters, "absent")).isNull();
    assertThat(QueryParameterValidation.single(parameters, "blank")).isNull();
    assertThat(QueryParameterValidation.single(parameters, "empty")).isNull();
  }

  @Test
  void should_returnTheValue_when_requiredValueIsPresent() {
    // Given / When / Then
    assertThat(QueryParameterValidation.required("metric", "VOLUME")).isEqualTo("VOLUME");
  }

  @Test
  void should_refuse_when_requiredValueIsMissing() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.required("metric", null))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("metric is required");
  }

  @Test
  void should_parseDate_when_valueIsIso8601() {
    // Given / When / Then
    assertThat(QueryParameterValidation.date("from", "2026-09-01"))
        .isEqualTo(LocalDate.of(2026, 9, 1));
    assertThat(QueryParameterValidation.date("from", null)).isNull();
  }

  @Test
  void should_refuseAsValidDate_when_dateIsMalformed() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.date("to", "01-09-2026"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("to must be a valid date (yyyy-MM-dd)");
  }

  @Test
  void should_refuseWithTheGivenWording_when_callerNamesTheExpectedForm() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.date("from", "nope", "an ISO date"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must be an ISO date (yyyy-MM-dd)");
  }

  @Test
  void should_acceptRange_when_eitherBoundIsOpenOrBoundsAreOrdered() {
    // Given
    LocalDate day = LocalDate.of(2026, 9, 1);

    // When / Then: none of these throws
    QueryParameterValidation.requireOrderedRange(null, null);
    QueryParameterValidation.requireOrderedRange(day, null);
    QueryParameterValidation.requireOrderedRange(null, day);
    QueryParameterValidation.requireOrderedRange(day, day);
  }

  @Test
  void should_refuseRange_when_fromIsAfterTo() {
    // Given
    LocalDate to = LocalDate.of(2026, 9, 1);

    // When / Then
    assertThatThrownBy(() -> QueryParameterValidation.requireOrderedRange(to.plusDays(1), to))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must not be after to");
  }

  @Test
  void should_returnZero_when_limitIsUnspecified() {
    // Given / When / Then
    assertThat(QueryParameterValidation.limit(null)).isZero();
  }

  @Test
  void should_returnTheLimit_when_limitIsANumberInRange() {
    // Given / When / Then
    assertThat(QueryParameterValidation.limit("25")).isEqualTo(25);
  }

  @Test
  void should_refuse_when_limitIsNotANumber() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.limit("ten"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("limit must be a number");
  }

  @Test
  void should_refuse_when_limitIsOutsideTheCursorBounds() {
    // Given / When / Then: CursorRequest owns the bound and refuses rather than clamps
    assertThatThrownBy(() -> QueryParameterValidation.limit("100000"))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_parseBooleanIgnoringCase_when_valueIsTrueOrFalse() {
    // Given / When / Then
    assertThat(QueryParameterValidation.bool("ownedOnly", null)).isFalse();
    assertThat(QueryParameterValidation.bool("ownedOnly", "FALSE")).isFalse();
    assertThat(QueryParameterValidation.bool("ownedOnly", "True")).isTrue();
  }

  @Test
  void should_refuse_when_booleanIsAnythingElse() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.bool("includeArchived", "yes"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("includeArchived must be true or false");
  }

  @Test
  void should_parseUuid_when_valueIsWellFormed() {
    // Given
    UUID id = UUID.fromString("0192f0c0-0000-7000-8000-000000000001");

    // When / Then
    assertThat(QueryParameterValidation.uuid("placeId", id.toString())).isEqualTo(id);
    assertThat(QueryParameterValidation.uuid("placeId", null)).isNull();
  }

  @Test
  void should_refuse_when_uuidIsMalformed() {
    // Given / When / Then
    assertThatThrownBy(() -> QueryParameterValidation.uuid("exerciseId", "not-a-uuid"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("exerciseId must be a valid UUID");
  }
}
