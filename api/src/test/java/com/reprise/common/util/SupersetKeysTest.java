package com.reprise.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SupersetKeysTest {

  private static final UUID A = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
  private static final UUID B = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");

  @Test
  void should_keepAKey_when_anAdjacentEntrySharesIt() {
    // given
    List<UUID> groups = Arrays.asList(A, A, null, B, B);

    // when / then
    assertThat(SupersetKeys.cleared(groups)).containsExactly(A, A, null, B, B);
  }

  @Test
  void should_clearAKey_when_noAdjacentEntrySharesIt() {
    // given: A's two holders are not neighbours, and B stands alone at the end
    List<UUID> groups = Arrays.asList(A, null, A, B);

    // when / then
    assertThat(SupersetKeys.cleared(groups)).containsExactly(null, null, null, null);
  }

  @Test
  void should_clearOnlyTheStray_when_aRunIsFollowedByAnotherKey() {
    // given
    List<UUID> groups = Arrays.asList(A, A, B, A);

    // when / then
    assertThat(SupersetKeys.cleared(groups)).containsExactly(A, A, null, null);
  }

  @Test
  void should_returnAnEmptyList_when_thereAreNoEntries() {
    // given / when / then
    assertThat(SupersetKeys.cleared(List.of())).isEmpty();
  }
}
