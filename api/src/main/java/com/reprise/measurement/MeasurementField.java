package com.reprise.measurement;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.reprise.exception.InvalidRequestException;

enum MeasurementField {
  WEIGHT_KG("weightKg", "kg", BodyMeasurement::getWeightKg),
  BODY_FAT_PERCENT("bodyFatPercent", "%", BodyMeasurement::getBodyFatPercent),
  WAIST_CM("waistCm", "cm", BodyMeasurement::getWaistCm),
  CHEST_CM("chestCm", "cm", BodyMeasurement::getChestCm),
  HIP_CM("hipCm", "cm", BodyMeasurement::getHipCm),
  ARM_CM("armCm", "cm", BodyMeasurement::getArmCm),
  THIGH_CM("thighCm", "cm", BodyMeasurement::getThighCm),
  NECK_CM("neckCm", "cm", BodyMeasurement::getNeckCm);

  private final String parameter;
  private final String unit;
  private final Function<BodyMeasurement, BigDecimal> reader;

  MeasurementField(String parameter, String unit, Function<BodyMeasurement, BigDecimal> reader) {
    this.parameter = parameter;
    this.unit = unit;
    this.reader = reader;
  }

  String parameter() {
    return parameter;
  }

  String unit() {
    return unit;
  }

  BigDecimal read(BodyMeasurement measurement) {
    return reader.apply(measurement);
  }

  static MeasurementField from(String raw) {
    if (raw != null) {
      for (MeasurementField field : values()) {
        if (field.parameter.equals(raw)) {
          return field;
        }
      }
    }
    throw new InvalidRequestException("field must be one of " + validParameters());
  }

  private static String validParameters() {
    return Arrays.stream(values())
        .map(MeasurementField::parameter)
        .collect(Collectors.joining(", "));
  }
}
