package com.reprise.routine;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.routine.dto.request.RoutineExerciseFields;

import lombok.RequiredArgsConstructor;

/**
 * The boundary between a routine's exercise children and the rows they become: the shape rules a
 * payload's entry list must satisfy, and the construction of the child rows themselves — from a
 * payload entry, or by copying another child.
 *
 * <p>Separate from {@link RoutineService} because that class owns the routine — who may touch it,
 * which version, its own fields, its pages — and one class cannot also carry the whole
 * payload-to-row boundary and stay inside the 300-line limit Checkstyle enforces. Separate from
 * {@link RoutineExerciseResolver} because that class holds rules that consult something else (the
 * catalogue's visibility rule, and an ordering derived from the whole list); what is here needs
 * nothing but the entry — or the row — in front of it.
 *
 * <p><b>The rules are {@code static} on purpose, and it is not a style preference.</b> A rule
 * reached through an injected collaborator is a rule the write path's own unit tests cannot
 * exercise, because those tests mock the collaborator and a mocked call enforces nothing. That is
 * why BR-01 sits here rather than beside the visibility rule in {@link RoutineExerciseResolver},
 * which every write-path test mocks. A static call cannot be stubbed, so a writer working from a
 * payload runs the real check under its own tests — {@code duplicate} copies rows rather than a
 * payload, so it has none of BR-01's shape to check.
 */
@Component
@RequiredArgsConstructor
class RoutineExerciseReconciler {

  private static final String EXERCISES = "exercises[";

  private final RoutineExerciseRepository routineExerciseRepository;
  private final Clock clock;

  /**
   * Refuses a payload that carries one child id twice. Checked explicitly rather than left to the
   * reconciliation, which resolves each id with {@code stored.remove}: a repeat does not silently
   * overwrite the first occurrence. The first entry to carry the id matches the stored row and
   * updates it; by the time the second is reached, {@code stored} no longer holds that id, so it
   * takes the <b>insert</b> path instead — two distinct instances end up in the same {@code
   * saveAll} call, both carrying the identical id. {@link com.reprise.common.entity.BaseEntity}
   * routes the save of the freshly built one through {@code persist} (its {@code isNew} flag is
   * still {@code true}), colliding with the primary key the matched instance already carries.
   * Measured directly against a real persistence context: {@code persist()} finds a
   * <em>different</em> object already registered under that id in the session's own identity map
   * and throws {@code org.hibernate.NonUniqueObjectException} right there — translated by Spring to
   * {@code org.springframework.dao.DuplicateKeyException} by the time a caller sees it. That
   * happens inside {@code persist()} itself, synchronously, before {@code saveAll} has issued any
   * SQL for either instance: not a silent overwrite, not the 200 a caller might expect from
   * something that quietly worked, and not a database constraint reached at a flush that never gets
   * that far. The catalogue importer grew the same guard after that defect shipped there.
   *
   * <p>An entry with no id at all is skipped. Two of those are two new rows, each minted an id of
   * its own, and they cannot collide.
   *
   * <p>The repeat is named, not the first occurrence: the first is a legitimate entry, and it is
   * the later one the client has to remove.
   */
  static void requireDistinctIds(List<RoutineExerciseFields> entries) {
    Set<UUID> seen = new HashSet<>(Math.max(16, entries.size() * 2));
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      UUID id = entries.get(i).id();
      if (id != null && !seen.add(id)) {
        violations.add(
            new FieldViolation(EXERCISES + i + "].id", "repeats an id used earlier in the list"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * Reconciles one routine's stored exercises against the list a replacement sent, matching on the
   * client's own child id. Four cases, and the entries are expected to arrive already densely
   * ordered — the order they are in is the order the survivors come back in, and the response is
   * built from that.
   *
   * <ul>
   *   <li>in the payload and stored live — the stored row is updated in place, and Hibernate raises
   *       its {@code version} at the flush;
   *   <li>stored live and absent from the payload — <b>tombstoned</b>, never removed. A hard delete
   *       would be re-inserted by the next sync from a device that still holds the row, which is
   *       what BR-08's tombstone exists to prevent;
   *   <li>in the payload and stored nowhere — inserted;
   *   <li>in the payload and stored <b>tombstoned</b> — revived: the tombstone is cleared and the
   *       row updated, mirroring the catalogue importer's upsert. Inserting instead would leave two
   *       rows under one client id, and the sync feed could not say which one the client means.
   * </ul>
   *
   * <p>The lookup is the unfiltered one on purpose. A live-only lookup makes the fourth case
   * indistinguishable from the third, and the primary key is what would report it — as a conflict
   * naming a constraint, for a request that was entirely legitimate.
   *
   * <p>A row already tombstoned and still absent keeps its original timestamp rather than being
   * stamped again, and is not written at all: BR-08 measures retention from the tombstone, and
   * refreshing it on every unrelated replacement would keep a deleted row alive indefinitely.
   *
   * <p>The clock is read <b>once</b> for the whole call, not once per dropped child, for {@link
   * #tombstoneAll}'s reason: two reads of a real clock differ by microseconds, and a replacement
   * dropping several children at once would otherwise write several different {@code deleted_at}
   * values for one write the client made at one moment.
   */
  List<RoutineExercise> reconcile(UUID routineId, List<RoutineExerciseFields> entries) {
    Map<UUID, RoutineExercise> stored = new HashMap<>();
    for (RoutineExercise row : routineExerciseRepository.findByRoutineId(routineId)) {
      stored.put(row.getId(), row);
    }
    List<RoutineExercise> survivors = new ArrayList<>(entries.size());
    for (RoutineExerciseFields entry : entries) {
      RoutineExercise matched = entry.id() == null ? null : stored.remove(entry.id());
      survivors.add(matched == null ? child(routineId, entry) : apply(matched, entry));
    }
    List<RoutineExercise> written = new ArrayList<>(survivors);
    Instant droppedAt = clock.instant();
    for (RoutineExercise abandoned : stored.values()) {
      if (!abandoned.isDeleted()) {
        abandoned.setDeletedAt(droppedAt);
        written.add(abandoned);
      }
    }
    SupersetGroups.clearDangling(survivors);
    routineExerciseRepository.saveAll(written);
    return survivors;
  }

  /**
   * Tombstones every live child of one routine, at an instant decided elsewhere. Called when the
   * routine itself is deleted: the parent and its children have to carry the <em>same</em>
   * timestamp, so the caller reads its clock once and hands the value in rather than each writer
   * asking separately — two reads of a real clock differ by microseconds, and the sync feed would
   * then replay a deletion whose children left before their parent.
   *
   * <p>The lookup is the <b>live-only</b> one, and that is a rule rather than an optimisation. A
   * row tombstoned by an earlier replacement keeps its original timestamp: BR-08 measures retention
   * in days from the tombstone, and re-stamping one here would restart that clock every time
   * something upstream happened to the routine.
   *
   * <p>Tombstoned, never deleted, for {@link #reconcile}'s reason — a hard delete would be
   * re-inserted by the next sync from a device that still holds the row.
   */
  void tombstoneAll(UUID routineId, Instant deletedAt) {
    List<RoutineExercise> live =
        routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routineId);
    for (RoutineExercise child : live) {
      child.setDeletedAt(deletedAt);
    }
    routineExerciseRepository.saveAll(live);
  }

  /**
   * BR-01: an entry names a catalogue exercise, or names one in free text, or both. {@code
   * chk_routine_exercises_identity} says the same thing at the table, but a constraint reached is a
   * 500 for something the client could have been told about.
   *
   * <p>Every offending index, not the first. A client sending twenty entries with three bad ones
   * would otherwise need three round trips to learn three facts this loop already has, and the API
   * convention is one document carrying an {@code errors} array.
   */
  static void requireIdentified(List<RoutineExerciseFields> entries) {
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      RoutineExerciseFields entry = entries.get(i);
      if (entry.exerciseId() == null && entry.customName() == null) {
        violations.add(
            new FieldViolation(EXERCISES + i + "]", "must carry exerciseId or customName"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * Every child of one routine, freshly built, in the order the entries arrive.
   *
   * <p>Runs the same adjacency pass {@link #reconcile} applies via {@link
   * SupersetGroups#clearDangling} — a key a created routine's payload names for one entry alone,
   * with no neighbour sharing it, is cleared here exactly as it would be if the same list reached
   * this aggregate through a replace instead. Without this call the two write paths disagreed: a
   * dangling key survived on create and was cleared on replace.
   */
  static List<RoutineExercise> children(UUID routineId, List<RoutineExerciseFields> entries) {
    List<RoutineExercise> children = new ArrayList<>(entries.size());
    for (RoutineExerciseFields entry : entries) {
      children.add(child(routineId, entry));
    }
    SupersetGroups.clearDangling(children);
    return children;
  }

  /**
   * Every live child of a source routine, copied onto a new one: a fresh id per row, {@code
   * order_index} carried over unchanged so the copy's dense order matches the source's. {@code
   * sourceChildren} is expected to already be the live-only, order-index-ascending list {@code
   * findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc} returns — a tombstoned row is excluded
   * by that lookup before this method ever sees it, so nothing here re-checks {@code deletedAt}.
   */
  static List<RoutineExercise> copyChildren(UUID routineId, List<RoutineExercise> sourceChildren) {
    List<RoutineExercise> copies = new ArrayList<>(sourceChildren.size());
    for (RoutineExercise source : sourceChildren) {
      copies.add(copyChild(routineId, source));
    }
    return copies;
  }

  /**
   * One child copy. Every field but {@code id} and {@code routineId} is taken from the source row
   * verbatim — there is no client payload here for {@link #apply} to read from, unlike {@link
   * #child(UUID, RoutineExerciseFields)}.
   */
  private static RoutineExercise copyChild(UUID routineId, RoutineExercise source) {
    RoutineExercise copy = new RoutineExercise();
    copy.setId(UuidV7.generate());
    copy.setRoutineId(routineId);
    copy.setExerciseId(source.getExerciseId());
    copy.setCustomName(source.getCustomName());
    copy.setOrderIndex(source.getOrderIndex());
    copy.setKind(source.getKind());
    copy.setSupersetGroup(source.getSupersetGroup());
    copy.setBodyweight(source.isBodyweight());
    copy.setTargetSets(source.getTargetSets());
    copy.setTargetReps(source.getTargetReps());
    copy.setTargetRestSeconds(source.getTargetRestSeconds());
    copy.setTargetDurationSeconds(source.getTargetDurationSeconds());
    copy.setTargetWeightKg(source.getTargetWeightKg());
    copy.setTargetSetReps(
        source.getTargetSetReps() == null ? null : new ArrayList<>(source.getTargetSetReps()));
    copy.setTargetSetWeightsKg(
        source.getTargetSetWeightsKg() == null
            ? null
            : new ArrayList<>(source.getTargetSetWeightsKg()));
    copy.setNote(source.getNote());
    return copy;
  }

  /**
   * One child row. The id is the client's where it sent one — an entry created offline keeps the
   * identity its device gave it — and minted here otherwise, because the row needs one either way.
   * Every other field is {@link #apply}'s, which the update path shares.
   */
  private static RoutineExercise child(UUID routineId, RoutineExerciseFields entry) {
    RoutineExercise child = new RoutineExercise();
    child.setId(entry.id() == null ? UuidV7.generate() : entry.id());
    child.setRoutineId(routineId);
    return apply(child, entry);
  }

  /**
   * Every field an entry carries, onto a row that already exists or one just built — the two paths
   * share this method so a field added to {@link RoutineExerciseFields} cannot be copied on insert
   * and forgotten on update.
   *
   * <p>Clearing {@code deletedAt} unconditionally is the whole of the revival case. On a live row
   * it writes the null that is already there; on a tombstoned one it is what brings the row back. A
   * branch here would be a branch that could be got the wrong way round.
   *
   * <p>{@code kind} falls back to {@code STRENGTH}, matching the column's own {@code DEFAULT}. That
   * default is unreachable through Hibernate, which names every mapped column in the {@code
   * INSERT}, so an entry that omits {@code kind} would otherwise meet the {@code NOT NULL} instead.
   */
  private static RoutineExercise apply(RoutineExercise child, RoutineExerciseFields entry) {
    child.setDeletedAt(null);
    child.setExerciseId(entry.exerciseId());
    child.setCustomName(entry.customName());
    child.setOrderIndex(entry.orderIndex());
    child.setKind(entry.kind() == null ? RoutineExerciseKind.STRENGTH : entry.kind());
    child.setSupersetGroup(entry.supersetGroup());
    child.setBodyweight(Boolean.TRUE.equals(entry.bodyweight()));
    child.setTargetSets(entry.targetSets());
    child.setTargetReps(entry.targetReps());
    child.setTargetRestSeconds(entry.targetRestSeconds());
    child.setTargetDurationSeconds(entry.targetDurationSeconds());
    child.setTargetWeightKg(entry.targetWeightKg());
    child.setTargetSetReps(
        entry.targetSetReps() == null ? null : new ArrayList<>(entry.targetSetReps()));
    child.setTargetSetWeightsKg(
        entry.targetSetWeightsKg() == null ? null : new ArrayList<>(entry.targetSetWeightsKg()));
    child.setNote(entry.note());
    return child;
  }
}
