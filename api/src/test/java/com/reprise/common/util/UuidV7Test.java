package com.reprise.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class UuidV7Test {

  @Test
  void should_setVersionAndVariantBits_when_generated() {
    // given / when
    UUID id = UuidV7.generate();

    // then
    assertThat(id.version()).isEqualTo(7);
    assertThat(id.variant()).isEqualTo(2);
  }

  @Test
  void should_encodeTheSuppliedTimestamp_when_generatedForAnInstant() {
    // given
    long millis = 1_754_800_000_000L;

    // when
    UUID id = UuidV7.generate(millis);

    // then: the top 48 bits of the most significant long are the timestamp
    assertThat(id.getMostSignificantBits() >>> 16).isEqualTo(millis);
  }

  @Test
  void should_sortInGenerationOrder_when_timestampsIncrease() {
    // given
    UUID earlier = UuidV7.generate(1_000L);
    UUID later = UuidV7.generate(2_000L);

    // then: lexicographic order of the canonical form matches time order,
    // which is what keeps the primary-key index from fragmenting
    assertThat(earlier.toString()).isLessThan(later.toString());
  }

  @Test
  void should_produceUniqueValues_when_generatedConcurrently() {
    // given
    Set<UUID> generated = ConcurrentHashMap.newKeySet();

    // when
    IntStream.range(0, 10_000).parallel().forEach(i -> generated.add(UuidV7.generate()));

    // then
    assertThat(generated).hasSize(10_000);
  }
}
