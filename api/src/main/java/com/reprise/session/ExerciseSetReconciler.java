package com.reprise.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.Exercise;
import com.reprise.session.dto.request.ExerciseSetFields;

import lombok.RequiredArgsConstructor;

/**
 * The boundary between one session exercise's set children and the rows they become: the
 * reconciliation of a payload's set list against what is stored, and the tombstoning of every set
 * beneath a whole exercise (or session) at once.
 *
 * <p>Unlike {@code RoutineExerciseReconciler}, this class carries no {@code requireIdentified}.
 * That rule enforces BR-01 — an entry must name a catalogue exercise or carry a free-text name —
 * against a record that has a field for each: {@code RoutineExerciseFields.exerciseId}/{@code
 * customName}, and {@code SessionExerciseFields.exerciseId}/{@code customName} the same way. {@link
 * ExerciseSetFields} has no such pair: a set names no exercise of its own, and {@code
 * sessionExerciseId} arrives as this class's own method parameter, never as part of the payload —
 * so there is no either/or identity here for a rule like BR-01 to check.
 *
 * <p><b>The stored rows arrive as a pre-loaded map, not a per-exercise query.</b> {@link
 * #reconcile} expects a caller to have already called {@link
 * ExerciseSetRepository#findBySessionExerciseIdIn} once for the whole session — tombstones
 * included, since revival needs them — grouped the answer by {@code sessionExerciseId}, and to call
 * {@link #reconcile} once per session exercise with that shared map. A query per exercise inside
 * this class would be an N+1 over the session's exercise list. {@link #reconcile} only ever reads
 * the entry filed under the {@code sessionExerciseId} it was given; entries filed under any other
 * key in the map are not touched, because they belong to a reconciliation the caller runs
 * separately, against a different session exercise.
 *
 * <p><b>This class does not check a set id for repeats at all — {@link
 * SessionPayloadRules#requireDistinctIds} does, once, over the whole request.</b> A per-exercise
 * check here could not catch a set id repeated across two different exercises, since {@link
 * #reconcile} only ever sees one exercise's own list; {@code SessionPayloadRules} runs first,
 * before any exercise is reconciled, with one {@code seenSetIds} shared across the whole payload.
 * Left unguarded, a caller that reconciled a payload repeating a set id across two session
 * exercises would have the second {@link #reconcile} call take the insert path for it, under an id
 * the first call's row already carries — the two-instances-under-one-id collision {@code
 * SessionPayloadRules.requireDistinctIds}'s own javadoc describes in full.
 *
 * <p><b>{@code droppedAt} and {@code deletedAt} are parameters, not clock reads.</b> This class has
 * no {@link java.time.Clock} of its own — every row a session-wide delete or replacement touches
 * has to carry the identical instant, and the only way to guarantee that is for the caller to read
 * its clock once and hand the value to every reconciler call that instant covers. Sub-project 2a
 * shipped the opposite defect: a reconciler read the clock inside its own per-child loop, so two
 * children dropped by one write ended up with two different timestamps a few microseconds apart,
 * and a sync feed replaying them would show children leaving before their parent.
 *
 * <p>Four reconciliation cases, matched on the client's own set id:
 *
 * <ul>
 *   <li>in the payload and stored live — updated in place, and Hibernate raises its {@code version}
 *       at the flush;
 *   <li>stored live and absent from the payload — <b>tombstoned</b>, never removed. A hard delete
 *       would be re-inserted by the next sync from a device that still holds the row;
 *   <li>in the payload and stored nowhere — inserted;
 *   <li>in the payload and stored <b>tombstoned</b> — revived: the tombstone is cleared and the row
 *       updated. Inserting instead would leave two rows under one client id, and the sync feed
 *       could not say which one the client means. This is the case the unfiltered lookup exists
 *       for.
 * </ul>
 *
 * <p>A row already tombstoned and still absent keeps its original timestamp rather than being
 * stamped again, and is not written at all: BR-08 measures retention from the tombstone, and
 * refreshing it on every unrelated replacement would keep a deleted row alive indefinitely.
 */
@Component
@RequiredArgsConstructor
class ExerciseSetReconciler {

  private final ExerciseSetRepository exerciseSetRepository;

  /**
   * Reconciles one session exercise's stored sets against the list a replacement sent — see the
   * class javadoc for the four cases. The entries are expected to arrive already densely ordered;
   * the order they are in is the order the survivors come back in.
   *
   * <p>{@code storedBySessionExercise} is read, never queried: only the entry filed under {@code
   * sessionExerciseId} is consulted, via {@link Map#getOrDefault} so a session exercise with no
   * stored sets at all (a brand-new one) needs no special-casing by the caller.
   */
  List<ExerciseSet> reconcile(
      UUID sessionExerciseId,
      List<ExerciseSetFields> sets,
      Map<UUID, List<ExerciseSet>> storedBySessionExercise,
      Instant droppedAt,
      Exercise exercise) {
    Map<UUID, ExerciseSet> stored = new HashMap<>();
    for (ExerciseSet row : storedBySessionExercise.getOrDefault(sessionExerciseId, List.of())) {
      stored.put(row.getId(), row);
    }
    List<ExerciseSet> survivors = new ArrayList<>(sets.size());
    for (ExerciseSetFields entry : sets) {
      ExerciseSet matched = entry.id() == null ? null : stored.remove(entry.id());
      survivors.add(
          matched == null
              ? child(sessionExerciseId, entry, exercise)
              : apply(matched, entry, perSide(entry, matched.isPerSide())));
    }
    List<ExerciseSet> written = new ArrayList<>(survivors);
    for (ExerciseSet abandoned : stored.values()) {
      if (!abandoned.isDeleted()) {
        abandoned.setDeletedAt(droppedAt);
        written.add(abandoned);
      }
    }
    exerciseSetRepository.saveAll(written);
    return survivors;
  }

  /**
   * Tombstones every live set filed under any of the given session exercises, at an instant decided
   * elsewhere. Called when a whole exercise (or a whole session) is deleted, covering every one of
   * its sets in a single call rather than one per exercise.
   *
   * <p>Guards the empty collection itself rather than leaning on the repository's own handling of
   * it. {@link ExerciseSetRepository#findBySessionExerciseIdIn}'s javadoc documents that Spring
   * Data's derived {@code …In(…)} binds an empty collection to a single {@code NULL} parameter; the
   * filtered lookup this method actually calls, {@link
   * ExerciseSetRepository#findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc}, is the
   * same kind of derived query and binds the same way, though its own javadoc does not restate it.
   * Either way it happens to answer "zero rows" correctly here — but that is a reason not to need
   * this guard for correctness, not a reason to spend the round trip proving it.
   *
   * <p>The lookup is the <b>live-only, filtered</b> one, and that is a rule rather than an
   * optimisation: a row tombstoned by an earlier replacement keeps its original timestamp, and
   * re-stamping it here would restart BR-08's retention clock every time something upstream
   * happened to its session exercise.
   */
  void tombstoneAll(Collection<UUID> sessionExerciseIds, Instant deletedAt) {
    if (sessionExerciseIds.isEmpty()) {
      return;
    }
    List<ExerciseSet> live =
        exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            sessionExerciseIds);
    for (ExerciseSet set : live) {
      set.setDeletedAt(deletedAt);
    }
    exerciseSetRepository.saveAll(live);
  }

  /**
   * One child row. The id is the client's where it sent one — a set recorded offline keeps the
   * identity its device gave it — and minted here otherwise, because the row needs one either way.
   * Every other field is {@link #apply}'s, which the update path shares.
   */
  private static ExerciseSet child(
      UUID sessionExerciseId, ExerciseSetFields entry, Exercise exercise) {
    ExerciseSet child = new ExerciseSet();
    child.setId(entry.id() == null ? UuidV7.generate() : entry.id());
    child.setSessionExerciseId(sessionExerciseId);
    return apply(child, entry, perSide(entry, exercise));
  }

  /**
   * Every field an entry carries, onto a row that already exists or one just built — the two paths
   * share this method so a field added to {@link ExerciseSetFields} cannot be copied on insert and
   * forgotten on update.
   *
   * <p>Clearing {@code deletedAt} unconditionally is the whole of the revival case. On a live row
   * it writes the null that is already there; on a tombstoned one it is what brings the row back.
   *
   * <p>{@code setType} falls back to its column's own {@code DEFAULT} ({@code 'WORKING'}) when the
   * entry omits it: {@code setType} is object-typed ({@link SetType}), and {@code set_type} is
   * {@code NOT NULL}, so a fallback that left it null would insert {@code NULL} and meet that
   * constraint. That default is unreachable through Hibernate, which names every mapped column in
   * the {@code INSERT}, so the fallback is what stands in for it.
   *
   * <p>{@code perSide} defaults (the stored row's flag, or the equipment's for a new set) and
   * {@code completed} falls back to {@code true}, for a different and more pressing reason. Both
   * map to primitive {@code boolean} on {@link ExerciseSet}, so omitting the fallback would not hit
   * any constraint — a primitive can never be {@code null}, so an entry that left one unset would
   * insert Java's own default, {@code false}, silently: a completed set recorded as not completed,
   * with {@code is_completed}'s column {@code DEFAULT true} never consulted, because Hibernate
   * names it in the {@code INSERT} regardless.
   */
  private static ExerciseSet apply(ExerciseSet set, ExerciseSetFields entry, boolean perSide) {
    set.setDeletedAt(null);
    set.setSetIndex(entry.setIndex());
    set.setSetType(entry.setType() == null ? SetType.WORKING : entry.setType());
    set.setReps(entry.reps());
    set.setRepsLabel(entry.repsLabel());
    set.setWeightKg(entry.weightKg());
    set.setPerSide(perSide);
    set.setDurationSeconds(entry.durationSeconds());
    set.setDistanceKm(entry.distanceKm());
    set.setRpm(entry.rpm());
    set.setRir(entry.rir());
    set.setRpe(entry.rpe());
    set.setRestSeconds(entry.restSeconds());
    set.setCompleted(entry.completed() == null || entry.completed());
    set.setNote(entry.note());
    return set;
  }

  // An omitted flag keeps a stored set's own; a new set takes its equipment's default.
  private static boolean perSide(ExerciseSetFields entry, boolean fallback) {
    return entry.perSide() != null ? entry.perSide() : fallback;
  }

  /** A new set's flag; the dry-run draft uses it too. */
  static boolean perSide(ExerciseSetFields entry, Exercise exercise) {
    return perSide(entry, exercise != null && "dumbbell".equals(exercise.getEquipment()));
  }
}
