package com.reprise.importer;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;

import com.reprise.exception.InvalidRequestException;
import com.reprise.user.UnitSystem;

/**
 * What the uploader knows that the file does not: the zone its wall-clock times were written in and
 * the unit of a weight that carries none. Only a preview reads a file, so only a preview needs it;
 * confirm receives rows that are already kilograms and instants.
 */
record ImportContext(ZoneId zone, WeightUnit unit) {

  static final ImportContext DEFAULT = new ImportContext(ZoneOffset.UTC, WeightUnit.KG);

  /**
   * Both parts are optional. A part that is sent and wrong is refused by name rather than ignored:
   * reading a file in the wrong zone or unit would be silent and every number would look plausible.
   */
  static ImportContext from(String timeZone, String weightUnit, UnitSystem account) {
    return new ImportContext(zone(timeZone), unit(weightUnit, account));
  }

  private static ZoneId zone(String timeZone) {
    if (timeZone == null || timeZone.isBlank()) {
      return ZoneOffset.UTC;
    }
    try {
      return ZoneId.of(timeZone.strip());
    } catch (DateTimeException e) {
      throw new InvalidRequestException("timeZone is not a valid IANA time zone: " + timeZone);
    }
  }

  private static WeightUnit unit(String weightUnit, UnitSystem account) {
    if (weightUnit == null || weightUnit.isBlank()) {
      return account == UnitSystem.IMPERIAL ? WeightUnit.LB : WeightUnit.KG;
    }
    try {
      return WeightUnit.valueOf(weightUnit.strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("weightUnit must be KG or LB: " + weightUnit);
    }
  }
}
