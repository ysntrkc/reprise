package com.reprise.fixture;

import java.math.BigDecimal;
import java.util.List;

import com.reprise.place.dto.RackEntryDto;
import com.reprise.place.dto.RackEntryDto.Plate;

/** Legacy (kilogram) rack entries and plates: the shape that predates native units. */
public final class RackEntryFixture {

  private RackEntryFixture() {}

  public static RackEntryDto legacy(
      String kind,
      String mode,
      BigDecimal baseKg,
      Integer implementCount,
      BigDecimal stepKg,
      BigDecimal minKg,
      BigDecimal maxKg,
      List<Plate> plates,
      List<BigDecimal> additions,
      List<BigDecimal> exclusions) {
    return new RackEntryDto(
        kind,
        mode,
        baseKg,
        implementCount,
        stepKg,
        minKg,
        maxKg,
        plates,
        additions,
        exclusions,
        null,
        null,
        null,
        null,
        null);
  }

  public static Plate kgPlate(BigDecimal sizeKg, Integer count) {
    return new Plate(sizeKg, null, count);
  }
}
