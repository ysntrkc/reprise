package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class SymptomExportCriteriaTest {

  @Test
  void should_acceptPdf_when_formatIsPdf() {
    // Given
    Map<String, String[]> parameters = Map.of("format", new String[] {"pdf"});

    // When
    SymptomExportCriteria criteria = SymptomExportCriteria.from(parameters);

    // Then
    assertThat(criteria.format()).isEqualTo(ExportFormat.PDF);
    assertThat(criteria.from()).isNull();
    assertThat(criteria.to()).isNull();
  }

  @Test
  void should_rejectProfile_when_profileParameterPresent() {
    // Given
    Map<String, String[]> parameters =
        Map.of("format", new String[] {"CSV"}, "profile", new String[] {"FULL"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Unknown query parameter: profile");
  }

  @Test
  void should_rejectMissingFormat_when_formatOmitted() {
    // Given
    Map<String, String[]> parameters = Map.of("from", new String[] {"2026-09-01"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("format is required: CSV, JSON or PDF");
  }

  @Test
  void should_rejectInvalidFormat_when_formatIsUnknown() {
    // Given
    Map<String, String[]> parameters = Map.of("format", new String[] {"XML"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("format must be one of CSV, JSON, PDF");
  }

  @Test
  void should_rejectMalformedDate_when_fromIsNotIso8601() {
    // Given
    Map<String, String[]> parameters =
        Map.of("format", new String[] {"CSV"}, "from", new String[] {"27-09-2026"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must be a valid date (yyyy-MM-dd)");
  }

  @Test
  void should_rejectMalformedDate_when_toIsNotIso8601() {
    // Given
    Map<String, String[]> parameters =
        Map.of("format", new String[] {"CSV"}, "to", new String[] {"2026/09/27"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("to must be a valid date (yyyy-MM-dd)");
  }

  @Test
  void should_rejectInvertedDates_when_fromIsAfterTo() {
    // Given
    Map<String, String[]> parameters =
        Map.of(
            "format", new String[] {"CSV"},
            "from", new String[] {"2026-09-27"},
            "to", new String[] {"2026-09-01"});

    // When / Then
    assertThatThrownBy(() -> SymptomExportCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must not be after to");
  }

  @Test
  void should_acceptEitherOpenEnd_when_fromOrToOmitted() {
    // Given: from only
    Map<String, String[]> fromOnly =
        Map.of("format", new String[] {"CSV"}, "from", new String[] {"2026-09-01"});

    // When
    SymptomExportCriteria criteriaFrom = SymptomExportCriteria.from(fromOnly);

    // Then
    assertThat(criteriaFrom.format()).isEqualTo(ExportFormat.CSV);
    assertThat(criteriaFrom.from()).isEqualTo(LocalDate.of(2026, 9, 1));
    assertThat(criteriaFrom.to()).isNull();

    // Given: to only
    Map<String, String[]> toOnly =
        Map.of("format", new String[] {"JSON"}, "to", new String[] {"2026-09-27"});

    // When
    SymptomExportCriteria criteriaTo = SymptomExportCriteria.from(toOnly);

    // Then
    assertThat(criteriaTo.format()).isEqualTo(ExportFormat.JSON);
    assertThat(criteriaTo.from()).isNull();
    assertThat(criteriaTo.to()).isEqualTo(LocalDate.of(2026, 9, 27));
  }

  @Test
  void should_bindValidDates_when_bothFromAndToSupplied() {
    // Given
    Map<String, String[]> parameters =
        Map.of(
            "format", new String[] {"CSV"},
            "from", new String[] {"2026-09-01"},
            "to", new String[] {"2026-09-27"});

    // When
    SymptomExportCriteria criteria = SymptomExportCriteria.from(parameters);

    // Then
    assertThat(criteria.format()).isEqualTo(ExportFormat.CSV);
    assertThat(criteria.from()).isEqualTo(LocalDate.of(2026, 9, 1));
    assertThat(criteria.to()).isEqualTo(LocalDate.of(2026, 9, 27));
  }
}
