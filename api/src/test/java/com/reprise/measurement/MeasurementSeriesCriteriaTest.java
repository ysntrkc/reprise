package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;

class MeasurementSeriesCriteriaTest {

  @Test
  void should_bindFieldAndRange_when_parametersAreKnown() {
    // Given
    Map<String, String[]> parameters =
        Map.of(
            "field", new String[] {"weightKg"},
            "from", new String[] {"2026-01-01"},
            "to", new String[] {"2026-09-22"});

    // When
    MeasurementSeriesCriteria criteria = MeasurementSeriesCriteria.from(parameters);

    // Then
    assertThat(criteria.field()).isEqualTo(MeasurementField.WEIGHT_KG);
    assertThat(criteria.from()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(criteria.to()).isEqualTo(LocalDate.of(2026, 9, 22));
  }

  @Test
  void should_listValidFields_when_fieldIsUnknown() {
    // Given/When/Then
    assertThatThrownBy(
            () -> MeasurementSeriesCriteria.from(Map.of("field", new String[] {"weight"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage(
            "field must be one of weightKg, bodyFatPercent, waistCm, chestCm, "
                + "hipCm, armCm, thighCm, neckCm");
  }

  @Test
  void should_rejectUnknownParameter_when_filterNameIsMisspelt() {
    // Given/When/Then
    assertThatThrownBy(
            () ->
                MeasurementSeriesCriteria.from(
                    Map.of(
                        "field", new String[] {"weightKg"},
                        "form", new String[] {"2026-01-01"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Unknown query parameter: form");
  }

  @Test
  void should_rejectRange_when_toIsBeforeFrom() {
    // Given/When/Then
    assertThatThrownBy(
            () ->
                MeasurementSeriesCriteria.from(
                    Map.of(
                        "field", new String[] {"weightKg"},
                        "from", new String[] {"2026-09-22"},
                        "to", new String[] {"2026-09-21"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("from must not be after to");
  }

  @Test
  void should_readTheMatchingDistinctValue_when_eachFieldIsSelected() {
    // Given: every numeric value is distinct, so a same-typed reader swap cannot pass.
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setWeightKg(new BigDecimal("70.01"));
    measurement.setBodyFatPercent(new BigDecimal("20.2"));
    measurement.setWaistCm(new BigDecimal("81.3"));
    measurement.setChestCm(new BigDecimal("92.4"));
    measurement.setHipCm(new BigDecimal("95.5"));
    measurement.setArmCm(new BigDecimal("35.6"));
    measurement.setThighCm(new BigDecimal("55.7"));
    measurement.setNeckCm(new BigDecimal("40.8"));

    // When/Then
    assertThat(MeasurementField.WEIGHT_KG.read(measurement)).isEqualByComparingTo("70.01");
    assertThat(MeasurementField.BODY_FAT_PERCENT.read(measurement)).isEqualByComparingTo("20.2");
    assertThat(MeasurementField.WAIST_CM.read(measurement)).isEqualByComparingTo("81.3");
    assertThat(MeasurementField.CHEST_CM.read(measurement)).isEqualByComparingTo("92.4");
    assertThat(MeasurementField.HIP_CM.read(measurement)).isEqualByComparingTo("95.5");
    assertThat(MeasurementField.ARM_CM.read(measurement)).isEqualByComparingTo("35.6");
    assertThat(MeasurementField.THIGH_CM.read(measurement)).isEqualByComparingTo("55.7");
    assertThat(MeasurementField.NECK_CM.read(measurement)).isEqualByComparingTo("40.8");
  }
}
