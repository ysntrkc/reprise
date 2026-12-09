package com.reprise.place.dto;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Bounds on the numbers of a native-unit rack entry, mirroring {@code nativeSchema} and {@code
 * nativeIsValid} in {@code web/src/features/equipment/model.ts} so the server refuses exactly what
 * the client would drop. Legacy kilogram entries never reach this class: they keep their old
 * limits. All arithmetic is exact {@link BigDecimal}; nothing is rounded into validity.
 */
final class NativeRackLimits {

  static final int MAX_PLATE_SIZES = 12;
  static final BigDecimal MAX_NUMBER = BigDecimal.valueOf(100_000);

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private NativeRackLimits() {}

  /** At most 12 distinct plate sizes, and every native number at most 100000. */
  static boolean withinLimits(RackEntryDto e) {
    List<BigDecimal> sizes = plateSizes(e);
    return sizes.size() <= MAX_PLATE_SIZES
        && distinct(sizes)
        && numbers(e, sizes).allMatch(v -> v.compareTo(MAX_NUMBER) <= 0);
  }

  /** On a pound entry, loads sit on the 0.1 lb grid and plate sizes on the 0.05 lb grid. */
  static boolean onPoundGrid(RackEntryDto e) {
    Stream<BigDecimal> loads =
        Stream.of(
                Stream.of(e.base(), e.step(), e.min(), e.max()),
                nullSafe(e.additions()).stream(),
                nullSafe(e.exclusions()).stream())
            .flatMap(s -> s)
            .filter(Objects::nonNull);
    return loads.allMatch(v -> onGrid(v, 10)) && plateSizes(e).stream().allMatch(v -> onGrid(v, 5));
  }

  /** Whether {@code value} is a whole multiple of {@code hundredths} hundredths of the unit. */
  private static boolean onGrid(BigDecimal value, int hundredths) {
    BigDecimal scaled = value.multiply(HUNDRED);
    if (scaled.signum() != 0 && scaled.stripTrailingZeros().scale() > 0) {
      return false;
    }
    return scaled.toBigInteger().mod(java.math.BigInteger.valueOf(hundredths)).signum() == 0;
  }

  private static boolean distinct(List<BigDecimal> sizes) {
    Set<BigDecimal> seen = new HashSet<>();
    return sizes.stream().map(BigDecimal::stripTrailingZeros).allMatch(seen::add);
  }

  private static Stream<BigDecimal> numbers(RackEntryDto e, List<BigDecimal> sizes) {
    return Stream.of(
            Stream.of(e.base(), e.step(), e.min(), e.max()),
            nullSafe(e.additions()).stream(),
            nullSafe(e.exclusions()).stream(),
            sizes.stream())
        .flatMap(s -> s)
        .filter(Objects::nonNull);
  }

  private static List<BigDecimal> plateSizes(RackEntryDto e) {
    return nullSafe(e.plates()).stream()
        .filter(Objects::nonNull)
        .map(RackEntryDto.Plate::size)
        .filter(Objects::nonNull)
        .toList();
  }

  private static <T> List<T> nullSafe(List<T> list) {
    return list == null ? List.of() : list;
  }
}
