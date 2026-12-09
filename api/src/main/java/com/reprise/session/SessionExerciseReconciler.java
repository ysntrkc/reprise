package com.reprise.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.Exercise;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

import lombok.RequiredArgsConstructor;

/**
 * The reconciliation of a session's exercise children against what is stored, and the caller that
 * drives {@link ExerciseSetReconciler} — the leaf beneath each surviving exercise — through the
 * same write. This is the middle level of the aggregate; it owns the leaf. The payload's own shape
 * rules, checked before any of this runs, live in {@link SessionPayloadRules}.
 *
 * <p><b>The stored sets are loaded once for the whole session, not once per exercise.</b> {@link
 * #reconcile} calls {@link ExerciseSetRepository#findBySessionExerciseIdIn} exactly once, over
 * every session exercise id this session has ever stored (tombstones included, since a revived
 * exercise's own tombstoned sets must be found too), groups the answer by {@code
 * sessionExerciseId}, and hands the same map to every {@link ExerciseSetReconciler#reconcile} call
 * {@link #reconcileSets} makes — querying per exercise would be an N+1 over the exercise list.
 *
 * <p><b>{@code droppedAt} and {@code deletedAt} are parameters, never clock reads.</b> This class
 * has no {@link java.time.Clock} of its own; it hands the instant it was given straight to {@link
 * ExerciseSetReconciler}, so every row one write touches, at either level, carries one instant.
 *
 * <p>See {@link SessionPayloadRules#requireDistinctIds} for the cross-exercise set-id gap it
 * closes, {@link #reconcile} for why exercises are saved before any set is driven, and {@link
 * #resolveMovedSets} for the set moved between two exercises in one payload — a case {@link
 * SessionPayloadRules#requireDistinctIds} does not and must not refuse.
 */
@Component
@RequiredArgsConstructor
class SessionExerciseReconciler {

  private final SessionExerciseRepository sessionExerciseRepository;
  private final ExerciseSetRepository exerciseSetRepository;
  private final ExerciseSetReconciler exerciseSetReconciler;

  /**
   * Reconciles one session's stored exercises against the list a replacement sent, matching on the
   * client's own child id — the same four cases {@link ExerciseSetReconciler#reconcile} documents,
   * one level up. The entries are expected to arrive already densely ordered; the order they are in
   * is the order the survivors come back in.
   *
   * <p><b>Exercises are saved before any set is driven — parent before children, so the foreign key
   * is satisfiable</b> ({@code RoutineService.create}'s own rule). {@code SessionExercise} and
   * {@code ExerciseSet} are joined by a plain {@code UUID}, not a JPA association, so Hibernate has
   * no dependency between them to infer. {@code hibernate.order_inserts: true} groups {@code
   * INSERT}s by entity type instead, ordering the groups by each type's first {@code persist()}
   * call in the flush — measured directly, not literal per-row call order — so it is {@code
   * sessionExerciseRepository.saveAll} running before {@link ExerciseSetReconciler#reconcile} that
   * puts the {@code SessionExercise} group ahead of the {@code ExerciseSet} one, not any ordering
   * within it. Reversed, a freshly built exercise driving its own freshly built set meets {@code
   * fk_sets_session_exercise} at the flush — reproduced against real PostgreSQL in {@code
   * SessionExerciseReconcilerIT}.
   *
   * <p>The lookup that finds what is stored is the unfiltered one, {@link
   * SessionExerciseRepository#findBySessionId}: a live-only lookup would make revival
   * indistinguishable from a genuine insert, reported as a primary-key conflict for a legitimate
   * request.
   *
   * <p>A set moved from one exercise to another in this same payload is re-pointed by {@link
   * #resolveMovedSets} before {@link #reconcileSets} drives either exercise's own set
   * reconciliation — see that method for why leaving it to the leaf alone fails.
   */
  List<SessionExercise> reconcile(
      UUID sessionId,
      List<SessionExerciseFields> entries,
      Instant droppedAt,
      Map<UUID, Exercise> exercises) {
    Map<UUID, SessionExercise> stored = new HashMap<>();
    for (SessionExercise row : sessionExerciseRepository.findBySessionId(sessionId)) {
      stored.put(row.getId(), row);
    }
    Map<UUID, List<ExerciseSet>> storedSets = loadStoredSets(stored.keySet());

    List<SessionExercise> survivors = matchOrBuild(sessionId, entries, stored);
    List<SessionExercise> written = new ArrayList<>(survivors);
    List<UUID> droppedIds = dropAbandoned(stored, droppedAt, written);
    SupersetGroups.clearDangling(survivors);
    sessionExerciseRepository.saveAll(written);

    resolveMovedSets(entries, survivors, storedSets);
    reconcileSets(entries, survivors, storedSets, droppedAt, exercises);
    exerciseSetReconciler.tombstoneAll(droppedIds, droppedAt);
    return survivors;
  }

  /**
   * Re-points a set moved from one exercise to another in this payload — its id appears once, under
   * a new parent, not twice. {@link ExerciseSetReconciler#reconcile} reads only the slice of {@code
   * storedSets} filed under the {@code sessionExerciseId} it is given: the old exercise's call
   * still finds the row there, and because that exercise's own entry no longer names the id,
   * tombstones it as abandoned; the new exercise's call finds no row under its own key — the set is
   * still filed under the old exercise's id — and takes the insert path, building a second instance
   * under an id {@code persist()} finds already registered to the first, thrown as {@code
   * NonUniqueObjectException} (measured directly: {@code
   * should_moveTheSetBetweenExercises_when_theSetIdAppearsOnlyOnceUnderTheNewParent} reds on this
   * exact exception before this method exists). Re-filing the row's slice membership and its own
   * {@code sessionExerciseId} before either call runs makes the new exercise's call find a match
   * instead, and removes the id from the old exercise's slice so its call never sees it at all.
   *
   * <p>Runs after {@link #matchOrBuild} (it reads {@code survivors}' own ids) and before {@link
   * #reconcileSets} (the leaf must see the re-filed slice, not the stale one) — those are the
   * actual ordering constraints. Its position relative to {@code sessionExerciseRepository.saveAll}
   * is not one of them: re-pointing a stored row is an {@code UPDATE} on an already-managed entity,
   * and Hibernate runs every {@code INSERT} in a flush before any {@code UPDATE} regardless of call
   * order, so a set moved onto a freshly built exercise does not need that exercise's row to exist
   * first — measured directly with a temporary probe, staging the re-point ahead of the new
   * parent's own {@code persist()} and flushing clean.
   */
  private static void resolveMovedSets(
      List<SessionExerciseFields> entries,
      List<SessionExercise> survivors,
      Map<UUID, List<ExerciseSet>> storedSets) {
    Map<UUID, ExerciseSet> byId = new HashMap<>();
    for (List<ExerciseSet> slice : storedSets.values()) {
      for (ExerciseSet set : slice) {
        byId.put(set.getId(), set);
      }
    }
    for (int i = 0; i < entries.size(); i++) {
      UUID targetExerciseId = survivors.get(i).getId();
      for (ExerciseSetFields setEntry : setsOf(entries.get(i))) {
        moveIfElsewhere(setEntry.id(), targetExerciseId, byId, storedSets);
      }
    }
  }

  /** One set, moved into {@code targetExerciseId}'s slice if it is currently filed elsewhere. */
  private static void moveIfElsewhere(
      UUID setId,
      UUID targetExerciseId,
      Map<UUID, ExerciseSet> byId,
      Map<UUID, List<ExerciseSet>> storedSets) {
    ExerciseSet set = setId == null ? null : byId.get(setId);
    if (set == null || set.getSessionExerciseId().equals(targetExerciseId)) {
      return;
    }
    storedSets.get(set.getSessionExerciseId()).remove(set);
    storedSets.computeIfAbsent(targetExerciseId, key -> new ArrayList<>()).add(set);
    set.setSessionExerciseId(targetExerciseId);
  }

  /** Matches or builds one survivor per entry, touching neither repository. */
  private List<SessionExercise> matchOrBuild(
      UUID sessionId, List<SessionExerciseFields> entries, Map<UUID, SessionExercise> stored) {
    List<SessionExercise> survivors = new ArrayList<>(entries.size());
    for (SessionExerciseFields entry : entries) {
      SessionExercise matched = entry.id() == null ? null : stored.remove(entry.id());
      survivors.add(matched == null ? child(sessionId, entry) : apply(matched, entry));
    }
    return survivors;
  }

  /**
   * Every exercise left in {@code stored} after matching, still live, tombstoned and appended to
   * {@code written}. Returns the dropped ids, for the leaf's own set cascade.
   */
  private static List<UUID> dropAbandoned(
      Map<UUID, SessionExercise> stored, Instant droppedAt, List<SessionExercise> written) {
    List<UUID> droppedIds = new ArrayList<>();
    for (SessionExercise abandoned : stored.values()) {
      if (!abandoned.isDeleted()) {
        abandoned.setDeletedAt(droppedAt);
        written.add(abandoned);
        droppedIds.add(abandoned.getId());
      }
    }
    return droppedIds;
  }

  /**
   * Drives {@link ExerciseSetReconciler#reconcile} once per entry, against the survivor built for
   * it — {@code entries} and {@code survivors} are the same size in the same order. Called only
   * after {@link #reconcile} has saved every survivor.
   */
  private void reconcileSets(
      List<SessionExerciseFields> entries,
      List<SessionExercise> survivors,
      Map<UUID, List<ExerciseSet>> storedSets,
      Instant droppedAt,
      Map<UUID, Exercise> exercises) {
    for (int i = 0; i < entries.size(); i++) {
      SessionExerciseFields entry = entries.get(i);
      Exercise exercise = entry.exerciseId() == null ? null : exercises.get(entry.exerciseId());
      exerciseSetReconciler.reconcile(
          survivors.get(i).getId(), setsOf(entry), storedSets, droppedAt, exercise);
    }
  }

  /**
   * Every stored set of this session, tombstones included, in one call. Guards the empty case
   * itself: {@link ExerciseSetRepository#findBySessionExerciseIdIn} binds an empty collection to a
   * single {@code NULL} and happens to answer "zero rows" correctly, but a brand-new session should
   * not spend the round trip proving that.
   */
  private Map<UUID, List<ExerciseSet>> loadStoredSets(Set<UUID> sessionExerciseIds) {
    if (sessionExerciseIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, List<ExerciseSet>> bySessionExercise = new HashMap<>();
    for (ExerciseSet set : exerciseSetRepository.findBySessionExerciseIdIn(sessionExerciseIds)) {
      bySessionExercise
          .computeIfAbsent(set.getSessionExerciseId(), key -> new ArrayList<>())
          .add(set);
    }
    return bySessionExercise;
  }

  /**
   * Tombstones every live exercise of one session, and every live set beneath them, at one instant
   * decided elsewhere — the caller reads its clock once so parent and children carry the same
   * value.
   *
   * <p>The exercise lookup is the live-only one, {@link
   * SessionExerciseRepository#findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc} — re-stamping
   * an already-tombstoned row would restart BR-08's retention clock. The live ids collected from it
   * go to {@link ExerciseSetReconciler#tombstoneAll}, which already guards the empty case itself.
   */
  void tombstoneAll(UUID sessionId, Instant deletedAt) {
    List<SessionExercise> live =
        sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(sessionId);
    List<UUID> liveIds = new ArrayList<>(live.size());
    for (SessionExercise exercise : live) {
      exercise.setDeletedAt(deletedAt);
      liveIds.add(exercise.getId());
    }
    sessionExerciseRepository.saveAll(live);
    exerciseSetReconciler.tombstoneAll(liveIds, deletedAt);
  }

  /** {@code entry.sets()}, never {@code null} — a payload that omits the list carries no sets. */
  private static List<ExerciseSetFields> setsOf(SessionExerciseFields entry) {
    return entry.sets() == null ? List.of() : entry.sets();
  }

  /**
   * One child row. The id is the client's where it sent one, minted here otherwise. Every other
   * field is {@link #apply}'s, which the update path shares.
   */
  private static SessionExercise child(UUID sessionId, SessionExerciseFields entry) {
    SessionExercise child = new SessionExercise();
    child.setId(entry.id() == null ? UuidV7.generate() : entry.id());
    child.setSessionId(sessionId);
    return apply(child, entry);
  }

  /**
   * Every field an entry carries, onto a row that already exists or one just built — the two paths
   * share this method so a field added to {@link SessionExerciseFields} cannot be copied on insert
   * and forgotten on update.
   *
   * <p>Clearing {@code deletedAt} unconditionally is the whole of the revival case, exactly as in
   * {@link ExerciseSetReconciler#apply}.
   *
   * <p>{@code kind} falls back to {@code STRENGTH} when omitted, unlike {@code
   * RoutineExerciseReconciler}'s fallback, which stands in for {@code routine_exercises.kind}'s own
   * column {@code DEFAULT}. {@code session_exercises.kind} is {@code NOT NULL} with <b>no</b>
   * column default (V4__create_sessions.sql:38) — this fallback is the only source of the value,
   * chosen to match the other aggregate rather than mirror one of this table's own.
   */
  private static SessionExercise apply(SessionExercise exercise, SessionExerciseFields entry) {
    exercise.setDeletedAt(null);
    exercise.setExerciseId(entry.exerciseId());
    exercise.setCustomName(entry.customName());
    exercise.setOrderIndex(entry.orderIndex());
    exercise.setKind(entry.kind() == null ? SessionExerciseKind.STRENGTH : entry.kind());
    exercise.setSupersetGroup(entry.supersetGroup());
    exercise.setBodyweight(Boolean.TRUE.equals(entry.bodyweight()));
    exercise.setTargetSets(entry.targetSets());
    exercise.setTargetReps(entry.targetReps());
    exercise.setTargetSetReps(
        entry.targetSetReps() == null ? null : new ArrayList<>(entry.targetSetReps()));
    exercise.setTargetWeightKg(entry.targetWeightKg());
    exercise.setTargetDurationSeconds(entry.targetDurationSeconds());
    exercise.setTargetRestSeconds(entry.targetRestSeconds());
    exercise.setNote(entry.note());
    return exercise;
  }
}
