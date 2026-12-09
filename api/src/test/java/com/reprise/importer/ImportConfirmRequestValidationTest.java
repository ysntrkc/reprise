package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.ExportRowBuilder;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.session.dto.response.SessionExportRow;

/** A confirm carries at most {@code MAX_ROWS} rows; over that is a 400 on {@code rows}. */
class ImportConfirmRequestValidationTest {

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  void should_accept_when_theRowsAreAtTheLimit() {
    // given
    ImportConfirmRequest request = requestOf(ImportConfirmRequest.MAX_ROWS);

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuseOnRows_when_theRowsExceedTheLimit() {
    // given: one over
    ImportConfirmRequest request = requestOf(ImportConfirmRequest.MAX_ROWS + 1);

    // when
    var violations = validator.validate(request);

    // then
    assertThat(violations)
        .extracting(ConstraintViolation::getPropertyPath)
        .extracting(Object::toString)
        .containsExactly("rows");
  }

  private static ImportConfirmRequest requestOf(int size) {
    SessionExportRow row = ExportRowBuilder.row().build();
    List<SessionExportRow> rows = Collections.nCopies(size, row);
    return new ImportConfirmRequest(rows, List.of());
  }
}
