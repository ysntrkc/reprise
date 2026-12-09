package com.reprise.export;

import java.math.BigDecimal;
import java.util.function.Function;

import com.reprise.measurement.dto.response.MeasurementExportRow;

/** The single ordered column set of a measurement export. */
public enum MeasurementColumn implements ColumnDefinition<MeasurementExportRow> {
  MEASURED_ON("measured_on", row -> text(row.measuredOn())),
  WEIGHT_KG("weight_kg", row -> text(row.weightKg())),
  BODY_FAT_PERCENT("body_fat_percent", row -> text(row.bodyFatPercent())),
  WAIST_CM("waist_cm", row -> text(row.waistCm())),
  CHEST_CM("chest_cm", row -> text(row.chestCm())),
  HIP_CM("hip_cm", row -> text(row.hipCm())),
  ARM_CM("arm_cm", row -> text(row.armCm())),
  THIGH_CM("thigh_cm", row -> text(row.thighCm())),
  NECK_CM("neck_cm", row -> text(row.neckCm())),
  NOTE("note", MeasurementExportRow::note);

  private final String header;
  private final Function<MeasurementExportRow, String> extractor;

  MeasurementColumn(String header, Function<MeasurementExportRow, String> extractor) {
    this.header = header;
    this.extractor = extractor;
  }

  @Override
  public String header() {
    return header;
  }

  @Override
  public String read(MeasurementExportRow row) {
    String value = extractor.apply(row);
    return value == null ? "" : value;
  }

  private static String text(Object value) {
    return value == null ? null : value.toString();
  }

  private static String text(BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }
}
