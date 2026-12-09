package com.reprise.session;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.session.dto.response.SessionExportRow;

interface ExportRowRepository extends JpaRepository<WorkoutSession, UUID> {

  /**
   * Every live set of one caller's, flattened, ordered so that the output is byte-stable: two
   * exports of unchanged data must produce identical files, which is what the round-trip test
   * asserts.
   *
   * <p>Null {@code from} or {@code to} means unbounded on that side. Both bounds are inclusive.
   *
   * <p><b>A tombstoned place or exercise still lends its NAME, and that is deliberate.</b> The
   * session, its exercises and its sets are all filtered on {@code deleted_at IS NULL}, because a
   * deleted row is not part of the user's history any more. The two tables joined for a name are
   * not: the session DID happen at that gym and DID use that movement, and this file is the backup.
   * Blanking the name would lose a fact the user can never recover, and the import resolves names
   * against the caller's own catalogue anyway. Do not "fix" this into a filter.
   *
   * <p><b>Both joins are scoped to the session's owner even so.</b> Session place writes now check
   * the authenticated owner's place, but rows written before that check can still hold a foreign
   * place id; the foreign key never enforced ownership. A join on id alone could print that
   * stranger's name into an export, so this query retains its own owner predicate. The exercise
   * join independently scopes private exercises; a catalogue exercise has no owner and remains
   * visible to everyone.
   *
   * <p><b>The result binds to {@link SessionExportRow} positionally, not by alias.</b> This is a
   * native query returning a Java {@code record}, and Spring Data's {@code TupleConverter} takes a
   * different path for that case than it does for the interface projections elsewhere in this
   * package ({@code SetRow}, {@code LastSessionRow}): it reads the JDBC {@code Tuple} by column
   * <i>index</i> into an {@code Object[]} and calls the record's canonical constructor with it,
   * never consulting the alias text at all. The aliases below ({@code sessionId}, {@code
   * performedOn}, and so on) are documentation for the reader, not a binding key — unlike {@code
   * SetRow} and {@code LastSessionRow}, which bind by getter name against a double-quoted alias and
   * would break if Postgres folded the case, this query works whether or not the aliases are
   * quoted, because nothing reads them.
   *
   * <p>The real invariant this leaves is: <b>this SELECT list's column order must exactly match
   * {@link SessionExportRow}'s component order.</b> Inserting a column here without adding the
   * matching component there — or the reverse — does not fail to compile and does not throw: every
   * component from the inserted point on silently receives the next column's value instead of its
   * own, and a mismatch between two adjacent same-typed columns (two {@code Short}s, two {@code
   * BigDecimal}s, two {@code UUID}s) passes the constructor's own type check too. That is exactly
   * the failure {@code ExportRowRepositoryIT}'s {@code
   * should_populateEveryComponent_when_theSessionTreeIsFullyDetailed} test exists to catch: every
   * component is given a distinct value there, so a positional shift moves an assertion's expected
   * value away from wherever the shifted-in value actually landed.
   */
  @Query(
      value =
          """
          SELECT s.id                       AS sessionId,
                 s.routine_id               AS routineId,
                 s.performed_on             AS performedOn,
                 p.name                     AS place,
                 s.status                   AS status,
                 s.started_at               AS startedAt,
                 s.completed_at             AS completedAt,
                 s.duration_seconds         AS sessionDurationSeconds,
                 s.perceived_effort         AS perceivedEffort,
                 s.note                     AS sessionNote,
                 se.id                      AS sessionExerciseId,
                 se.order_index             AS orderIndex,
                 se.exercise_id             AS exerciseId,
                 COALESCE(e.name, se.custom_name) AS exerciseName,
                 se.kind                    AS kind,
                 se.is_bodyweight           AS bodyweight,
                 se.superset_group          AS supersetGroup,
                 se.note                    AS exerciseNote,
                 se.target_sets             AS targetSets,
                 se.target_reps             AS targetReps,
                 se.target_set_reps         AS targetSetReps,
                 se.target_weight_kg        AS targetWeightKg,
                 se.target_duration_seconds AS targetDurationSeconds,
                 se.target_rest_seconds     AS targetRestSeconds,
                 es.id                      AS setId,
                 es.set_index               AS setIndex,
                 es.set_type                AS setType,
                 es.reps                    AS reps,
                 es.reps_label              AS repsLabel,
                 es.weight_kg               AS weightKg,
                 es.per_side                AS perSide,
                 es.duration_seconds        AS setDurationSeconds,
                 es.distance_km             AS distanceKm,
                 es.rpm                     AS rpm,
                 es.rir                     AS rir,
                 es.rpe                     AS rpe,
                 es.rest_seconds            AS restSeconds,
                 es.is_completed            AS completed,
                 es.note                    AS setNote
          FROM workout_sessions s
          LEFT JOIN places p
                 ON p.id = s.place_id AND p.owner_id = s.user_id
          LEFT JOIN session_exercises se
                 ON se.session_id = s.id AND se.deleted_at IS NULL
          LEFT JOIN exercises e
                 ON e.id = se.exercise_id
                AND (e.owner_id IS NULL OR e.owner_id = s.user_id)
          LEFT JOIN exercise_sets es
                 ON es.session_exercise_id = se.id AND es.deleted_at IS NULL
          WHERE s.user_id = :userId
            AND s.deleted_at IS NULL
            AND (CAST(:from AS date) IS NULL OR s.performed_on >= CAST(:from AS date))
            AND (CAST(:to   AS date) IS NULL OR s.performed_on <= CAST(:to   AS date))
          ORDER BY s.performed_on, s.id, se.order_index, es.set_index
          """,
      nativeQuery = true)
  List<SessionExportRow> exportRows(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
