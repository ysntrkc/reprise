package com.reprise.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DenseOrderTest {

  private record Entry(UUID id, Short index) {
    Entry withIndex(short i) {
      return new Entry(id, i);
    }
  }

  private static List<Entry> order(List<Entry> entries) {
    return DenseOrder.apply(entries, Entry::index, Entry::id, Entry::withIndex);
  }

  private static final UUID A = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
  private static final UUID B = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");

  @Test
  void should_renumberFromZero_when_theClientSendsSparseIndexes() {
    // given
    List<Entry> entries = List.of(new Entry(A, (short) 40), new Entry(B, (short) 10));

    // when
    List<Entry> dense = order(entries);

    // then
    assertThat(dense).containsExactly(new Entry(B, (short) 0), new Entry(A, (short) 1));
  }

  @Test
  void should_sortAnAbsentIndexLast_when_othersCarryOne() {
    // given
    List<Entry> entries = List.of(new Entry(A, null), new Entry(B, (short) 5));

    // when
    List<Entry> dense = order(entries);

    // then
    assertThat(dense).containsExactly(new Entry(B, (short) 0), new Entry(A, (short) 1));
  }

  @Test
  void should_breakATieByIdRatherThanInputOrder_when_twoEntriesShareAnIndex() {
    // given
    List<Entry> entries = List.of(new Entry(B, (short) 3), new Entry(A, (short) 3));

    // when
    List<Entry> dense = order(entries);

    // then
    assertThat(dense).containsExactly(new Entry(A, (short) 0), new Entry(B, (short) 1));
  }

  @Test
  void should_keepInputOrder_when_twoEntriesCarryNeitherIndexNorId() {
    // given
    Entry first = new Entry(null, null);
    Entry second = new Entry(null, null);

    // when
    List<Entry> dense = order(List.of(first, second));

    // then
    assertThat(dense).containsExactly(new Entry(null, (short) 0), new Entry(null, (short) 1));
  }

  @Test
  void should_returnAnEmptyList_when_thereAreNoEntries() {
    // given, when, then
    assertThat(order(List.of())).isEmpty();
  }
}
