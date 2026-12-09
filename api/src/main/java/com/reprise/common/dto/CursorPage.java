package com.reprise.common.dto;

import java.util.List;
import java.util.function.Function;

import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;

/**
 * One page of a cursor-paginated list. Offset pagination is not used anywhere in Reprise: it is
 * incompatible with incremental sync.
 */
public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) {

  /**
   * Builds a page from an over-fetch. Callers query {@code limit + 1} rows; the extra row is the
   * proof that another page exists and is not returned to the client.
   */
  public static <T> CursorPage<T> of(List<T> fetched, int limit, Function<T, Position> positionOf) {
    return ofEncoded(fetched, limit, item -> CursorCodec.encode(positionOf.apply(item)));
  }

  /**
   * The same over-fetch, for a caller whose sort key is not a date. An overload taking {@code
   * Function<T, NamePosition>} would not compile — it erases to the same signature as the method
   * above.
   */
  public static <T> CursorPage<T> ofEncoded(
      List<T> fetched, int limit, Function<T, String> cursorOf) {
    if (limit < 1) {
      // A caller bug, not client input — CursorRequest already rejected that. Failing here
      // with a message beats an ArrayIndexOutOfBounds three frames deeper.
      throw new IllegalArgumentException("limit must be positive, got " + limit);
    }
    boolean hasMore = fetched.size() > limit;
    List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
    String nextCursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
    return new CursorPage<>(items, nextCursor, hasMore);
  }

  /** The same page with each item converted, in order; cursor and {@code hasMore} carry over. */
  public <R> CursorPage<R> map(Function<? super T, ? extends R> mapper) {
    return new CursorPage<>(items.stream().<R>map(mapper).toList(), nextCursor, hasMore);
  }
}
