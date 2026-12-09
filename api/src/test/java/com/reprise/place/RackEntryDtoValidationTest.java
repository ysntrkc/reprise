package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.RackEntryFixture;
import com.reprise.place.dto.RackEntryDto;

/** An entry is valid in exactly one form: legacy kilograms, or a native unit-carrying one. */
class RackEntryDtoValidationTest {

  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private static RackEntryDto legacy() {
    return RackEntryFixture.legacy(
        "BARBELL",
        "COUNT",
        BigDecimal.valueOf(20),
        1,
        null,
        null,
        null,
        List.of(RackEntryFixture.kgPlate(BigDecimal.valueOf(10), 4)),
        null,
        null);
  }

  private static RackEntryDto nativeLb(
      BigDecimal baseKg, BigDecimal base, List<RackEntryDto.Plate> plates) {
    return new RackEntryDto(
        "BARBELL", "COUNT", baseKg, 1, null, null, null, plates, null, null, "lb", base, null, null,
        null);
  }

  private static RackEntryDto.Plate lbPlate(String size) {
    return new RackEntryDto.Plate(null, new BigDecimal(size), 2);
  }

  @Test
  void should_accept_when_theEntryIsLegacyKilograms() {
    assertThat(VALIDATOR.validate(legacy())).isEmpty();
  }

  @Test
  void should_accept_when_theEntryIsNativePounds() {
    RackEntryDto entry = nativeLb(null, BigDecimal.valueOf(45), List.of(lbPlate("45")));

    assertThat(VALIDATOR.validate(entry)).isEmpty();
  }

  @Test
  void should_refuse_when_aNativeEntryAlsoCarriesBaseKg() {
    RackEntryDto entry = nativeLb(BigDecimal.valueOf(20), BigDecimal.valueOf(45), List.of());

    assertThat(VALIDATOR.validate(entry)).isNotEmpty();
  }

  @Test
  void should_refuse_when_aNativeEntryHasNoBase() {
    assertThat(VALIDATOR.validate(nativeLb(null, null, List.of()))).isNotEmpty();
  }

  @Test
  void should_refuse_when_aNativeEntryHasAKilogramPlate() {
    RackEntryDto entry =
        nativeLb(
            null, BigDecimal.valueOf(45), List.of(new RackEntryDto.Plate(BigDecimal.TEN, null, 2)));

    assertThat(VALIDATOR.validate(entry)).isNotEmpty();
  }

  @Test
  void should_refuse_when_aLegacyEntryCarriesNativePlateSize() {
    RackEntryDto entry =
        RackEntryFixture.legacy(
            "BARBELL",
            "COUNT",
            BigDecimal.valueOf(20),
            1,
            null,
            null,
            null,
            List.of(lbPlate("45")),
            null,
            null);

    assertThat(VALIDATOR.validate(entry)).isNotEmpty();
  }

  @Test
  void should_refuse_when_aLegacyEntryCarriesNativeNumbersWithoutAUnit() {
    RackEntryDto entry =
        new RackEntryDto(
            "BARBELL",
            "COUNT",
            BigDecimal.valueOf(20),
            1,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            BigDecimal.valueOf(45),
            null,
            null,
            null);

    assertThat(VALIDATOR.validate(entry)).isNotEmpty();
  }

  @Test
  void should_refuse_when_theUnitIsNeitherKgNorLb() {
    RackEntryDto entry =
        new RackEntryDto(
            "BARBELL",
            "COUNT",
            null,
            1,
            null,
            null,
            null,
            null,
            null,
            null,
            "stone",
            BigDecimal.TEN,
            null,
            null,
            null);

    assertThat(VALIDATOR.validate(entry)).isNotEmpty();
  }

  @Test
  void should_refuse_when_aNativeBaseIsNegativeOrAPlateSizeIsZero() {
    assertThat(VALIDATOR.validate(nativeLb(null, BigDecimal.valueOf(-1), List.of()))).isNotEmpty();
    assertThat(VALIDATOR.validate(nativeLb(null, BigDecimal.valueOf(45), List.of(lbPlate("0")))))
        .isNotEmpty();
  }

  @Test
  void should_accept_when_aNativeRangeEntryUsesMinMaxStep() {
    RackEntryDto entry =
        new RackEntryDto(
            "FIXED_DUMBBELL",
            "RANGE",
            null,
            2,
            null,
            null,
            null,
            null,
            null,
            null,
            "lb",
            BigDecimal.ZERO,
            BigDecimal.valueOf(5),
            BigDecimal.valueOf(5),
            BigDecimal.valueOf(100));

    assertThat(VALIDATOR.validate(entry)).isEmpty();
  }

  // ---------------------------------------------------------------- native limits (46b)

  private static RackEntryDto nativeEntry(
      String unit,
      String base,
      String step,
      String min,
      String max,
      List<RackEntryDto.Plate> plates,
      List<BigDecimal> additions,
      List<BigDecimal> exclusions) {
    return new RackEntryDto(
        "BARBELL",
        "COUNT",
        null,
        1,
        null,
        null,
        null,
        plates,
        additions,
        exclusions,
        unit,
        dec(base),
        dec(step),
        dec(min),
        dec(max));
  }

  private static BigDecimal dec(String v) {
    return v == null ? null : new BigDecimal(v);
  }

  private static RackEntryDto lbBase(String base) {
    return nativeEntry("lb", base, null, null, null, List.of(), null, null);
  }

  private static RackEntryDto lbPlates(String... sizes) {
    List<RackEntryDto.Plate> plates =
        java.util.Arrays.stream(sizes).map(RackEntryDtoValidationTest::lbPlate).toList();
    return nativeEntry("lb", "45", null, null, null, plates, null, null);
  }

  @Test
  void should_accept_when_aPoundBaseIsWholeOrOnTheTenthGrid() {
    // given/when/then: 45, 45.0 and 45.1 are all on the 0.1 lb grid
    assertThat(VALIDATOR.validate(lbBase("45"))).isEmpty();
    assertThat(VALIDATOR.validate(lbBase("45.0"))).isEmpty();
    assertThat(VALIDATOR.validate(lbBase("45.1"))).isEmpty();
  }

  @Test
  void should_refuse_when_aPoundBaseIsOffTheTenthGrid() {
    assertThat(VALIDATOR.validate(lbBase("45.05"))).isNotEmpty();
    assertThat(VALIDATOR.validate(lbBase("45.15"))).isNotEmpty();
    assertThat(VALIDATOR.validate(lbBase("45.001"))).isNotEmpty();
  }

  @Test
  void should_refuse_when_aPoundStepMinMaxAdditionOrExclusionIsOffTheTenthGrid() {
    assertThat(
            VALIDATOR.validate(nativeEntry("lb", "0", "2.55", null, null, List.of(), null, null)))
        .isNotEmpty();
    assertThat(VALIDATOR.validate(nativeEntry("lb", "0", "5", "0.05", null, List.of(), null, null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(nativeEntry("lb", "0", "5", null, "100.25", List.of(), null, null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry("lb", "45", null, null, null, List.of(), List.of(dec("1.25")), null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry("lb", "45", null, null, null, List.of(), null, List.of(dec("2.75")))))
        .isNotEmpty();
  }

  @Test
  void should_acceptPoundPlates_when_theyAreOnTheFiveHundredthGrid() {
    assertThat(VALIDATOR.validate(lbPlates("45", "2.5", "1.25", "0.5", "45.05"))).isEmpty();
  }

  @Test
  void should_refuse_when_aPoundPlateIsOffTheFiveHundredthGrid() {
    assertThat(VALIDATOR.validate(lbPlates("1.23"))).isNotEmpty();
  }

  @Test
  void should_notApplyTheGrid_when_theNativeUnitIsKilograms() {
    RackEntryDto entry =
        nativeEntry(
            "kg",
            "20.123",
            "1.234",
            null,
            null,
            List.of(new RackEntryDto.Plate(null, new BigDecimal("1.234"), 2)),
            null,
            null);

    assertThat(VALIDATOR.validate(entry)).isEmpty();
  }

  @Test
  void should_refuse_when_aNativeNumberExceedsOneHundredThousand() {
    assertThat(
            VALIDATOR.validate(
                nativeEntry("kg", "100000", null, null, null, List.of(), null, null)))
        .isEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry("kg", "100001", null, null, null, List.of(), null, null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(nativeEntry("kg", "0", "100001", null, null, List.of(), null, null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(nativeEntry("kg", "0", null, null, "100001", List.of(), null, null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry("kg", "0", null, null, null, List.of(), List.of(dec("100001")), null)))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry("kg", "0", null, null, null, List.of(), null, List.of(dec("100001")))))
        .isNotEmpty();
    assertThat(
            VALIDATOR.validate(
                nativeEntry(
                    "kg",
                    "0",
                    null,
                    null,
                    null,
                    List.of(new RackEntryDto.Plate(null, new BigDecimal("100001"), 1)),
                    null,
                    null)))
        .isNotEmpty();
  }

  @Test
  void should_refuse_when_aPlateCountIsAboveOneHundredOrFractionalOrNegative() {
    RackEntryDto tooMany =
        nativeEntry(
            "lb",
            "45",
            null,
            null,
            null,
            List.of(new RackEntryDto.Plate(null, BigDecimal.TEN, 101)),
            null,
            null);
    RackEntryDto negative =
        nativeEntry(
            "lb",
            "45",
            null,
            null,
            null,
            List.of(new RackEntryDto.Plate(null, BigDecimal.TEN, -1)),
            null,
            null);
    RackEntryDto edge =
        nativeEntry(
            "lb",
            "45",
            null,
            null,
            null,
            List.of(new RackEntryDto.Plate(null, BigDecimal.TEN, 100)),
            null,
            null);

    assertThat(VALIDATOR.validate(tooMany)).isNotEmpty();
    assertThat(VALIDATOR.validate(negative)).isNotEmpty();
    assertThat(VALIDATOR.validate(edge)).isEmpty();
  }

  @Test
  void should_refuse_when_aNativeEntryHasMoreThanTwelvePlateSizes() {
    String[] twelve = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12"};
    String[] thirteen = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13"};

    assertThat(VALIDATOR.validate(lbPlates(twelve))).isEmpty();
    assertThat(VALIDATOR.validate(lbPlates(thirteen))).isNotEmpty();
  }

  @Test
  void should_refuse_when_aNativeEntryRepeatsAPlateSize() {
    // 45 and 45.0 are the same size
    assertThat(VALIDATOR.validate(lbPlates("45", "45.0"))).isNotEmpty();
    assertThat(VALIDATOR.validate(lbPlates("45", "35"))).isEmpty();
  }

  @Test
  void should_notTightenLegacyEntries_when_theyHaveManyDuplicateOrHugeValues() {
    // legacy kilogram entries keep exactly the limits they always had
    List<RackEntryDto.Plate> plates = new java.util.ArrayList<>();
    for (int i = 0; i < 15; i++) {
      plates.add(RackEntryFixture.kgPlate(new BigDecimal("1.234"), 2));
    }
    RackEntryDto entry =
        RackEntryFixture.legacy(
            "BARBELL",
            "COUNT",
            new BigDecimal("200000.123"),
            1,
            null,
            null,
            null,
            plates,
            List.of(new BigDecimal("999999.999")),
            null);

    assertThat(VALIDATOR.validate(entry)).isEmpty();
  }
}
