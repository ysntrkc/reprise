package com.reprise.session;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.common.util.DenseOrder;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exercise.Exercise;
import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

import lombok.RequiredArgsConstructor;

/**
 * The rules a session's exercise list must satisfy before it is written: exercise visibility,
 * bodyweight and kind seeds, and dense ordering of the list and each exercise's sets.
 *
 * <p>Written ahead of {@code WorkoutSessionService} and its controller, so the rules carry their
 * own unit tests, ones that do not need a session write to exercise them — both now exist and call
 * this class. It is the session's own: package-private, and its list methods take {@link
 * SessionExerciseFields} and {@link ExerciseSetFields}, both session DTOs, so nothing here is
 * reachable from outside this package. The routine aggregate has the identical rule in its own
 * {@code RoutineExerciseResolver} rather than sharing this one; what the two aggregates do share
 * crosses through public ports instead — the visibility rule through {@link ExerciseVisibility},
 * the dense-ordering rule through {@link DenseOrder}.
 */
@Component
@RequiredArgsConstructor
class SessionExerciseResolver {

  private final ExerciseVisibility exerciseVisibility;

  /**
   * Resolves exercise metadata and, when required, refuses an entry the caller cannot see. {@code
   * fk_session_exercises_exercise} permits any row in {@code exercises}, and the session being
   * written is legitimately the caller's own, so no ownership check on the session catches it.
   *
   * <p><b>An existence oracle.</b> Without this check the two outcomes differ — a genuine exercise
   * id belonging to anyone is accepted, while a fabricated one reaches the foreign key and is
   * refused as a conflict. That gap is enough to ask whether an arbitrary id names a real row, so a
   * missing exercise and another user's private exercise must answer identically here: both are
   * refused with the same field violation, naming neither cause.
   *
   * <p><b>A cross-user reference nothing could clean up.</b> A stored row would hold a foreign key
   * into another user's private data, and {@code fk_session_exercises_exercise} declares no {@code
   * ON DELETE} action, so that exercise could not be removed while a stranger's session pointed at
   * it. Deletion in this project is deliberately auditable rather than cascading, so the reference
   * would outlive every route its owner has.
   *
   * <p>The criteria are {@link ExerciseVisibility}'s own contract, not this class's: a visible
   * exercise exists, is not tombstoned, and is either a global catalogue row or the caller's own.
   * This resolver only asks the port and acts on the answer — restating the criteria here is how
   * two copies of the same rule come to disagree.
   *
   * <p>A 400 rather than a 404: the session being written exists and the fault is in the payload.
   * The message names the array index, because a client sending many entries cannot otherwise tell
   * which one was refused.
   *
   * <p>One query for the whole list, and one refusal for every index it condemns. The ids are
   * collected first and asked about together; a lookup per entry would be as many round trips as
   * entries, and throwing at the first bad index would make the client pay those round trips at the
   * other end instead — the answer already names every one of them. {@link FieldViolationException}
   * is an {@link InvalidRequestException}, so the status is unchanged and a single violation reads
   * exactly as it did before.
   */
  Map<UUID, Exercise> resolveVisible(
      UUID userId, List<SessionExerciseFields> entries, boolean requireVisible) {
    Set<UUID> referenced = new LinkedHashSet<>();
    for (SessionExerciseFields entry : entries) {
      if (entry.exerciseId() != null) {
        referenced.add(entry.exerciseId());
      }
    }
    if (referenced.isEmpty()) {
      return Map.of();
    }
    Map<UUID, Exercise> visible = exerciseVisibility.visibleExercises(userId, referenced);
    if (requireVisible) {
      requireAllVisible(entries, visible.keySet());
    }
    return visible;
  }

  private static void requireAllVisible(List<SessionExerciseFields> entries, Set<UUID> visible) {
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      UUID exerciseId = entries.get(i).exerciseId();
      if (exerciseId != null && !visible.contains(exerciseId)) {
        violations.add(
            new FieldViolation(
                "exercises[" + i + "].exerciseId", "does not name an exercise you can use"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * The session's exercise list with {@code bodyweight} defaulted from the catalogue: an entry that
   * omits the flag takes {@code true} when the exercise it names is a bodyweight movement, and
   * {@code false} otherwise. An entry that states the flag is returned untouched. The routine
   * aggregate's {@code RoutineExerciseResolver#withSeededBodyweight} is the twin of this method,
   * and its javadoc carries the reasoning in full; what follows is only what is session-specific.
   *
   * <p><b>Both aggregates seed, because otherwise they disagree.</b> Design document §5.3 has the
   * seed apply when composing "a routine entry or a session exercise", and until this method
   * existed only the routine half was wired: a freehand session naming the catalogue's {@code
   * Pullups} stored {@code false}, and {@code RoutineDraftFactory} then carried that {@code false}
   * into a routine drafted from it — {@code SessionExerciseResponse.bodyweight} is a primitive, so
   * it autoboxes non-null and the routine's own seed correctly declined to override it. Two
   * supported routes, the same user and the same exercise, two stored flags. Seeding here is what
   * closes it; loosening the routine's {@code != null} rule would have broken the override instead.
   *
   * <p><b>{@code != null}, not {@code Boolean.TRUE.equals}</b>, for the routine's reason: the seed
   * is a default, and only a null test can tell an explicit client {@code false} — a pull-up on an
   * assisted machine — from a field nobody filled in.
   *
   * <p>An entry naming no catalogue exercise — {@code customName} alone — seeds {@code false}:
   * there is no row to read {@code equipment} from, and BR-01 already guarantees it names one or
   * the other.
   *
   * <p>One query for the whole list, and only for the ids that actually need it, exactly as {@link
   * #resolveVisible} does and for the same reason: the catalogue is reachable only through {@link
   * ExerciseVisibility}, whose whole-list shape exists so a session with twenty entries costs one
   * round trip rather than twenty. A payload where every entry already states its flag — every
   * entry composed from a routine, for one — asks nothing at all.
   */
  List<SessionExerciseFields> withSeededBodyweight(
      UUID userId, List<SessionExerciseFields> entries) {
    Set<UUID> unseeded = new LinkedHashSet<>();
    for (SessionExerciseFields entry : entries) {
      if (entry.bodyweight() == null && entry.exerciseId() != null) {
        unseeded.add(entry.exerciseId());
      }
    }
    Set<UUID> bodyweight =
        unseeded.isEmpty() ? Set.of() : exerciseVisibility.bodyweightIds(userId, unseeded);
    List<SessionExerciseFields> seeded = new ArrayList<>(entries.size());
    for (SessionExerciseFields entry : entries) {
      seeded.add(
          entry.bodyweight() != null
              ? entry
              : entry.withBodyweight(
                  entry.exerciseId() != null && bodyweight.contains(entry.exerciseId())));
    }
    return List.copyOf(seeded);
  }

  /** Seeds absent entry kinds from visible exercises for REST and future MCP callers. */
  List<SessionExerciseFields> withSeededKind(UUID userId, List<SessionExerciseFields> entries) {
    Set<UUID> unseeded = new LinkedHashSet<>();
    for (SessionExerciseFields entry : entries) {
      if (entry.kind() == null && entry.exerciseId() != null) {
        unseeded.add(entry.exerciseId());
      }
    }
    Map<UUID, ExerciseKind> kinds =
        unseeded.isEmpty() ? Map.of() : exerciseVisibility.defaultKinds(userId, unseeded);
    List<SessionExerciseFields> seeded = new ArrayList<>(entries.size());
    for (SessionExerciseFields entry : entries) {
      ExerciseKind kind =
          entry.kind() == null && entry.exerciseId() != null ? kinds.get(entry.exerciseId()) : null;
      seeded.add(kind == null ? entry : entry.withKind(SessionExerciseKind.valueOf(kind.name())));
    }
    return List.copyOf(seeded);
  }

  /**
   * The session's exercise list, in the stored order: densely numbered from zero. The rule itself —
   * the fallbacks for a missing index, a missing id and the {@code short} counter — lives in {@link
   * DenseOrder} now; this method only supplies the session's own accessors.
   */
  List<SessionExerciseFields> inDenseOrder(List<SessionExerciseFields> entries) {
    return DenseOrder.apply(
        entries,
        SessionExerciseFields::orderIndex,
        SessionExerciseFields::id,
        SessionExerciseFields::withOrderIndex);
  }

  /**
   * One session exercise's sets, in the stored order: densely numbered from zero. Same rule, same
   * {@link DenseOrder} delegation, applied to the leaf of the aggregate instead of its middle
   * level.
   */
  List<ExerciseSetFields> setsInDenseOrder(List<ExerciseSetFields> sets) {
    return DenseOrder.apply(
        sets, ExerciseSetFields::setIndex, ExerciseSetFields::id, ExerciseSetFields::withSetIndex);
  }

  /**
   * The dense exercise list, with each entry's own set list renumbered too — {@link #inDenseOrder}
   * applied to the whole list, then {@link #setsInDenseOrder} applied to every surviving entry's
   * own sets, joined into one payload because {@link SessionExerciseReconciler#reconcile} expects
   * to receive a set list already in its final order. {@link SessionExerciseFields} has no {@code
   * withSets}, unlike its {@code withOrderIndex} — every other field this method copies is carried
   * over from {@code entry} unchanged, already settled by {@link #inDenseOrder} before this method
   * ever sees it, so a full record rebuild is the only way to attach the dense set list without
   * also re-deriving the order it was just given. <b>Every field, not a chosen few</b> — {@code
   * supersetGroup} and {@code bodyweight} used to be hardcoded to {@code null} here, silently
   * dropping whatever the client sent on both real write paths, {@code SessionWritePipeline#insert}
   * and {@code SessionReplaceWriter#replace} — the same class of bug {@link
   * RoutineExerciseReconciler#copyChild} had, but unguarded by any test until {@code
   * SessionCreateIT#should_carryBodyweightAndSupersetGroup_when_created} and {@code
   * SessionReplaceIT#should_carryBodyweightAndSupersetGroup_when_replaced} closed the gap.
   */
  List<SessionExerciseFields> inDenseOrderWithSets(List<SessionExerciseFields> entries) {
    List<SessionExerciseFields> dense = inDenseOrder(entries);
    List<SessionExerciseFields> result = new ArrayList<>(dense.size());
    for (SessionExerciseFields entry : dense) {
      List<ExerciseSetFields> denseSets = setsInDenseOrder(setsOf(entry));
      result.add(
          new SessionExerciseFields(
              entry.id(),
              entry.exerciseId(),
              entry.customName(),
              entry.orderIndex(),
              entry.kind(),
              entry.supersetGroup(),
              entry.bodyweight(),
              entry.targetSets(),
              entry.targetReps(),
              entry.targetSetReps(),
              entry.targetWeightKg(),
              entry.targetDurationSeconds(),
              entry.targetRestSeconds(),
              entry.note(),
              denseSets));
    }
    return result;
  }

  /** {@code entry.sets()}, never {@code null} — a payload that omits the list carries no sets. */
  private static List<ExerciseSetFields> setsOf(SessionExerciseFields entry) {
    return entry.sets() == null ? List.of() : entry.sets();
  }
}
