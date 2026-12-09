package com.reprise.common.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Renumbers a client-sent list to {@code 0..n-1}, so the order stored is the server's rather than
 * whatever arithmetic the client happened to do. A routine's exercises use it today; sub-project 2b
 * adds two more callers, a session's exercises and the sets within one session exercise, which is
 * why the rule was moved here before being copied rather than after.
 *
 * <p>Taken as function parameters rather than an interface the request records implement. Three
 * records across two packages would otherwise have to agree on a supertype forever, and the point
 * of extracting is to share twelve lines, not to couple two aggregates.
 *
 * <p><b>Both fallbacks are load-bearing and both were defects first.</b> An absent index maps to
 * {@code Integer.MAX_VALUE} and sorts last, because a client appending an entry may leave the index
 * to the server. An absent id sorts last among its ties rather than being dereferenced, because a
 * bare {@code thenComparing} made a payload of two id-less entries a 500. Two entries carrying
 * neither still tie, and keep their input order because {@code Stream.sorted()} is stable — which
 * is also why the tie-break cannot be dropped: without it the sort becomes a no-op that returns
 * client order unchanged, and every test written against already-ordered input still passes.
 *
 * <p>The counter is a {@code short} because all three index columns are {@code smallint}. Every
 * caller bounds its list size well below the point that matters: {@code
 * RoutineExerciseFields.MAX_PER_ROUTINE}, {@code SessionExerciseFields.MAX_EXERCISES_PER_SESSION}
 * and {@code ExerciseSetFields.MAX_SETS_PER_EXERCISE} are each wired as a {@code @Size} on the
 * request field the caller here receives already validated. At 32768 entries the counter would wrap
 * to −32768 and the next {@code List.get} would throw — unreachable through any of the three today,
 * but only because each caller's own bound holds; it is not a property of this class.
 */
public final class DenseOrder {

  private DenseOrder() {}

  public static <T> List<T> apply(
      List<T> entries,
      Function<T, Short> index,
      Function<T, UUID> identity,
      BiFunction<T, Short, T> withIndex) {
    List<T> sorted =
        entries.stream()
            .sorted(
                Comparator.comparingInt(
                        (T e) -> index.apply(e) == null ? Integer.MAX_VALUE : index.apply(e))
                    .thenComparing(identity, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
    List<T> dense = new ArrayList<>(sorted.size());
    for (short i = 0; i < sorted.size(); i++) {
      dense.add(withIndex.apply(sorted.get(i), i));
    }
    return dense;
  }
}
