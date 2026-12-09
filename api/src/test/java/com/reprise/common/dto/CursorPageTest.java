package com.reprise.common.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.NamePosition;
import com.reprise.common.util.CursorCodec.Position;

class CursorPageTest {

  private record Row(LocalDate date, UUID id) {}

  private static List<Row> rows(int count) {
    return IntStream.range(0, count)
        .mapToObj(i -> new Row(LocalDate.of(2026, 8, 1).plusDays(i), UUID.randomUUID()))
        .toList();
  }

  private static Position positionOf(Row row) {
    return new Position(row.date(), row.id());
  }

  @Test
  void should_reportNoMorePages_when_fetchedCountIsAtOrBelowLimit() {
    // given: the caller fetched limit + 1 and got back only limit
    List<Row> fetched = rows(3);

    // when
    CursorPage<Row> page = CursorPage.of(fetched, 3, CursorPageTest::positionOf);

    // then
    assertThat(page.items()).hasSize(3);
    assertThat(page.hasMore()).isFalse();
    assertThat(page.nextCursor()).isNull();
  }

  @Test
  void should_dropTheExtraRowAndEmitCursor_when_fetchedCountExceedsLimit() {
    // given: limit + 1 rows came back, proving another page exists
    List<Row> fetched = rows(4);

    // when
    CursorPage<Row> page = CursorPage.of(fetched, 3, CursorPageTest::positionOf);

    // then
    assertThat(page.items()).hasSize(3);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decode(page.nextCursor())).isEqualTo(positionOf(fetched.get(2)));
  }

  @Test
  void should_returnEmptyPage_when_nothingWasFetched() {
    // given / when
    CursorPage<Row> page = CursorPage.of(List.of(), 50, CursorPageTest::positionOf);

    // then
    assertThat(page.items()).isEmpty();
    assertThat(page.hasMore()).isFalse();
    assertThat(page.nextCursor()).isNull();
  }

  @Test
  void should_emitTheCursorOfTheLastReturnedRow_when_theSortKeyIsNotADate() {
    // given: a name-ordered list, whose cursor the caller encodes itself — an overload taking
    // Function<T, NamePosition> would erase to the same signature as of()
    List<Row> fetched = rows(4);

    // when
    CursorPage<Row> page =
        CursorPage.ofEncoded(
            fetched, 3, row -> CursorCodec.encode(new NamePosition("row", row.id())));

    // then: the extra row proved another page exists but is not the one the cursor points at
    assertThat(page.items()).hasSize(3);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decodeName(page.nextCursor()))
        .isEqualTo(new NamePosition("row", fetched.get(2).id()));
  }

  @Test
  void should_neverAskForACursor_when_thereIsNoNextPage() {
    // given / when: no extra row came back, so there is nothing to point at and the caller's
    // encoder must not be invoked at all
    CursorPage<Row> page =
        CursorPage.ofEncoded(
            rows(3),
            3,
            row -> {
              throw new AssertionError("cursor requested for a page that has no successor");
            });

    // then
    assertThat(page.items()).hasSize(3);
    assertThat(page.hasMore()).isFalse();
    assertThat(page.nextCursor()).isNull();
  }

  @Test
  void should_keepCursorAndOrder_when_itemsAreMapped() {
    // given: a page that has a successor
    List<Row> fetched = rows(4);
    CursorPage<Row> page = CursorPage.of(fetched, 3, CursorPageTest::positionOf);

    // when
    CursorPage<UUID> mapped = page.map(Row::id);

    // then: each item converted in place, the cursor metadata carried over untouched
    assertThat(mapped.items())
        .containsExactly(fetched.get(0).id(), fetched.get(1).id(), fetched.get(2).id());
    assertThat(mapped.nextCursor()).isEqualTo(page.nextCursor());
    assertThat(mapped.hasMore()).isTrue();
  }

  @Test
  void should_failFast_when_limitIsNotPositive() {
    // given / when / then: a non-positive limit here is a programming error in the caller,
    // not client input — CursorRequest already rejected that — so the failure is an
    // IllegalArgumentException with a message, not an ArrayIndexOutOfBounds three frames deep
    assertThatThrownBy(() -> CursorPage.of(rows(1), 0, CursorPageTest::positionOf))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("limit");
  }
}
