package com.reprise.session.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.reprise.session.dto.request.PatchSessionRequest.ClearableField;

class PatchSessionRequestTest {

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  private static PatchSessionRequest withValueFor(ClearableField field, Set<ClearableField> clear) {
    return new PatchSessionRequest(
        null,
        field == ClearableField.PLACE_ID ? UUID.randomUUID() : null,
        field == ClearableField.STARTED_AT ? Instant.parse("2026-10-01T08:00:00Z") : null,
        field == ClearableField.DURATION_SECONDS ? 60 : null,
        field == ClearableField.PERCEIVED_EFFORT ? (short) 7 : null,
        field == ClearableField.NOTE ? "x" : null,
        null,
        clear);
  }

  @ParameterizedTest
  @EnumSource(ClearableField.class)
  void should_refuseNamingTheField_when_itIsBothSetAndCleared(ClearableField field) {
    // given
    PatchSessionRequest request = withValueFor(field, Set.of(field));

    // when
    Set<ConstraintViolation<PatchSessionRequest>> violations = validator.validate(request);

    // then
    assertThat(violations)
        .extracting(v -> v.getPropertyPath().toString())
        .containsExactly(field.jsonName());
  }

  @ParameterizedTest
  @EnumSource(ClearableField.class)
  void should_accept_when_aClearedFieldCarriesNoValue(ClearableField field) {
    // given / when / then
    assertThat(validator.validate(withValueFor(null, Set.of(field)))).isEmpty();
  }

  @Test
  void should_accept_when_clearFieldsIsAbsentOrEmpty() {
    // given / when / then
    assertThat(validator.validate(withValueFor(ClearableField.NOTE, null))).isEmpty();
    assertThat(validator.validate(withValueFor(ClearableField.NOTE, Set.of()))).isEmpty();
  }

  @Test
  void should_refuse_when_clearFieldsHoldsANullMember() {
    // given
    Set<ClearableField> withNull = new HashSet<>();
    withNull.add(null);

    // when / then
    assertThat(validator.validate(withValueFor(null, withNull))).isNotEmpty();
  }

  @Test
  void should_nameARealComponent_when_anyFieldIsClearable() {
    // given: a renamed component would leave a clear name that no longer matches the body
    Set<String> components =
        Arrays.stream(PatchSessionRequest.class.getRecordComponents())
            .map(RecordComponent::getName)
            .collect(Collectors.toSet());

    // when / then
    for (ClearableField field : ClearableField.values()) {
      assertThat(components).contains(field.jsonName());
    }
  }
}
