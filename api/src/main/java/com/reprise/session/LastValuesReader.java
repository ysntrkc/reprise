package com.reprise.session;

import static java.util.stream.Collectors.toSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.LastValuesResponse;

import lombok.RequiredArgsConstructor;

/**
 * The most recent set data per exercise — {@code GET /workout-sessions/last-values}. {@link
 * SessionFromRoutineDrafter} reads through this same reader for the from-routine prefill, so the
 * endpoint and the prefill answer from one query path rather than two.
 *
 * <p><b>Three queries, whether the caller asks about one exercise or two hundred.</b> The winning
 * session per id, then those sessions' live entries, then those entries' live sets. No per-exercise
 * loop, for the reason {@code ExerciseVisibility}'s own javadoc gives for taking a whole list: a
 * call per entry is twenty round trips for a question one {@code IN} answers.
 */
@Component
@RequiredArgsConstructor
class LastValuesReader {

  private final WorkoutSessionRepository workoutSessionRepository;
  private final SessionExerciseRepository sessionExerciseRepository;
  private final ExerciseSetRepository exerciseSetRepository;
  private final ExerciseVisibility exerciseVisibility;
  private final SessionMapper sessionMapper;

  /**
   * Visibility first, before any set is loaded: an id naming a stranger's private exercise is
   * dropped here, and an id with no completed history is dropped by the query itself. Both are
   * absent from the result and neither can be told from the other, which is the point.
   */
  LastValuesResponse read(UUID userId, LastValuesCriteria criteria) {
    Set<UUID> visible = exerciseVisibility.visibleIds(userId, criteria.exerciseIds());
    if (visible.isEmpty()) {
      return new LastValuesResponse(List.of());
    }
    List<LastSessionRow> winners =
        workoutSessionRepository.findLastCompletedPerExercise(userId, visible);
    if (winners.isEmpty()) {
      return new LastValuesResponse(List.of());
    }
    return new LastValuesResponse(assemble(winners, entriesByExercise(winners)));
  }

  /**
   * The second and third queries. The entry lookup is a cross product — asked for sessions {A, B}
   * and exercises {X, Y} it returns X in B too — so it is narrowed to the winning pairs before its
   * sets are loaded.
   */
  private Map<UUID, List<SessionExercise>> entriesByExercise(List<LastSessionRow> winners) {
    Set<UUID> sessionIds = winners.stream().map(LastSessionRow::getSessionId).collect(toSet());
    Set<UUID> exerciseIds = winners.stream().map(LastSessionRow::getExerciseId).collect(toSet());
    Set<String> wanted =
        winners.stream().map(row -> pair(row.getSessionId(), row.getExerciseId())).collect(toSet());
    Map<UUID, List<SessionExercise>> byExercise = new HashMap<>();
    sessionExerciseRepository
        .findBySessionIdInAndExerciseIdInAndDeletedAtIsNullOrderByOrderIndexAsc(
            sessionIds, exerciseIds)
        .stream()
        .filter(entry -> wanted.contains(pair(entry.getSessionId(), entry.getExerciseId())))
        .forEach(
            entry ->
                byExercise
                    .computeIfAbsent(entry.getExerciseId(), key -> new ArrayList<>())
                    .add(entry));
    return byExercise;
  }

  private List<ExerciseLastValues> assemble(
      List<LastSessionRow> winners, Map<UUID, List<SessionExercise>> byExercise) {
    List<SessionExercise> allEntries = byExercise.values().stream().flatMap(List::stream).toList();
    Map<UUID, List<ExerciseSet>> setsByEntry =
        SessionSetLoader.liveByExercise(exerciseSetRepository, allEntries);
    List<ExerciseLastValues> items = new ArrayList<>(winners.size());
    for (LastSessionRow row : winners) {
      List<SessionExercise> entries = byExercise.get(row.getExerciseId());
      if (entries == null || entries.isEmpty()) {
        continue;
      }
      List<ExerciseSetResponse> sets = flatten(entries, setsByEntry);
      items.add(
          new ExerciseLastValues(
              row.getExerciseId(), row.getSessionId(), row.getPerformedOn(), topSet(sets), sets));
    }
    return List.copyOf(items);
  }

  /**
   * An exercise logged twice in the winning session contributes both entries, in {@code
   * (orderIndex, setIndex)} order. Taking only the first entry would answer "your last three sets"
   * to someone who did six. The entry list arrives ordered by {@code orderIndex}, and each entry's
   * sets arrive ordered by {@code setIndex}, so concatenating in that order is the whole rule.
   */
  private List<ExerciseSetResponse> flatten(
      List<SessionExercise> entries, Map<UUID, List<ExerciseSet>> setsByEntry) {
    List<ExerciseSetResponse> sets = new ArrayList<>();
    for (SessionExercise entry : entries) {
      setsByEntry.getOrDefault(entry.getId(), List.of()).stream()
          .map(sessionMapper::toResponse)
          .forEach(sets::add);
    }
    return List.copyOf(sets);
  }

  /**
   * The heaviest eligible set by the <b>stored</b> {@code weightKg}, ties to the higher {@code
   * reps}, then to the lowest {@code setIndex}. Eligible means live and not {@code WARMUP}; {@code
   * DROP} and {@code FAILURE} stay eligible, both being real working sets.
   *
   * <p><b>{@code perSide} is not doubled and {@code repsLabel} is never parsed.</b> Sub-project 9
   * has since ruled on both, and this reader's choice matches the ruling rather than merely
   * anticipating it: {@code TotalVolumeMetric} is the only place a per-side load doubles (R3) —
   * doubling here would have decided, early and in the wrong package, that the same rule governs
   * top-set weight, and would report 80 for a set the user entered as 40 — and no {@code
   * ProgressionMetric} parses {@code repsLabel} at all (R4), so doing it here would still have been
   * {@code EstimatedOneRepMaxMetric} implemented a second time, breaking on {@code 8/leg}. The two
   * readers stay deliberately independent rather than sharing a rule: this one answers "what did I
   * do last time," analytics answers "what is my best," and a later reader must not assume they
   * agree just because the rulings happen to match this reader's choice today.
   *
   * <p>{@code null} when no eligible set carries a weight — a cardio or hold exercise gets no top
   * set rather than a fabricated zero.
   */
  static ExerciseSetResponse topSet(List<ExerciseSetResponse> sets) {
    return sets.stream()
        .filter(set -> set.setType().countsTowardTargets())
        .filter(set -> set.weightKg() != null)
        .max(
            Comparator.comparing(ExerciseSetResponse::weightKg)
                .thenComparing(set -> set.reps() == null ? Short.MIN_VALUE : set.reps())
                .thenComparing(ExerciseSetResponse::setIndex, Comparator.reverseOrder()))
        .orElse(null);
  }

  private static String pair(UUID sessionId, UUID exerciseId) {
    return sessionId + ":" + exerciseId;
  }
}
