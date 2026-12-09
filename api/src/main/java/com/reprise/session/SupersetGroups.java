package com.reprise.session;

import java.util.List;
import java.util.UUID;

import com.reprise.common.util.SupersetKeys;

/**
 * The adjacency rule behind {@code session_exercises.superset_group}: two rows are one unit when
 * they sit next to each other in {@code orderIndex} and carry the same key. A key no neighbour
 * shares means nothing, and is cleared.
 *
 * <p>Its own class rather than two private methods on {@link SessionExerciseReconciler} because
 * that file stands at the 300-line ceiling Checkstyle enforces, and because the rule is worth a
 * name: {@code SupersetGroups.clearDangling} says what the pass does where a private helper buried
 * in reconciliation would not.
 *
 * <p>The rule itself is {@link SupersetKeys#cleared}, shared with {@code com.reprise.routine} over
 * bare keys. This adapter over {@link SessionExercise} rows is not shared: {@link SessionExercise}
 * and {@code RoutineExercise} are separate aggregates with separate lifecycles and no supertype,
 * which is the same reason the two reconcilers duplicate their {@code apply} methods.
 */
final class SupersetGroups {

  private SupersetGroups() {}

  /**
   * Clears every key no adjacent survivor shares. Run on the ordered survivor list <b>before</b> it
   * is saved, so the cleared value is what reaches the row rather than a second write after it.
   *
   * <p>Left uncleaned the value is a latent bug and not a cosmetic one: a later reorder could move
   * an unrelated exercise next to the orphan and recreate a pairing the user never asked for.
   *
   * <p>A row whose key survives is assigned the key it already held — the same value, so
   * Hibernate's dirty check sees no change and no needless {@code UPDATE} follows.
   */
  static void clearDangling(List<SessionExercise> survivors) {
    List<UUID> cleaned =
        SupersetKeys.cleared(survivors.stream().map(SessionExercise::getSupersetGroup).toList());
    for (int index = 0; index < survivors.size(); index++) {
      survivors.get(index).setSupersetGroup(cleaned.get(index));
    }
  }
}
