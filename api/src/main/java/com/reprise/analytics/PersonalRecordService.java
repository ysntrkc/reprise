package com.reprise.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.analytics.dto.response.PersonalRecordResponse;
import com.reprise.analytics.dto.response.PersonalRecordsResponse;
import com.reprise.analytics.dto.response.ProducingSet;
import com.reprise.analytics.metric.DistanceMetric;
import com.reprise.analytics.metric.DurationMetric;
import com.reprise.analytics.metric.EstimatedOneRepMaxMetric;
import com.reprise.analytics.metric.SetEligibility;
import com.reprise.analytics.metric.TopSetWeightMetric;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SetEntry;

import lombok.RequiredArgsConstructor;

/**
 * Derives personal records on read — no stored table. {@code V18} drops {@code personal_records},
 * which was written but never queried; this computes six record types from {@link
 * SessionReader#eligibleSets}, the same source {@link ProgressionService} reads.
 *
 * <p>Five record types are a single set's best effort; {@code MAX_VOLUME} is the one session
 * aggregate, because volume has no single-set meaning worth recording. See {@link RecordType} for
 * the full semantics and {@link ProducingSet} for why the producing set matters.
 *
 * <p>Arithmetic that a {@code ProgressionMetric} already owns — the Epley estimate above all — is
 * reused through that metric's public helper rather than re-derived here, so the formula exists in
 * exactly one place.
 */
@Service
@RequiredArgsConstructor
public class PersonalRecordService {

  /** Earliest occurrence wins every tie: sorting ascending makes {@code max} keep the first. */
  private static final Comparator<SetEntry> CHRONOLOGICAL =
      Comparator.comparing(SetEntry::performedOn)
          .thenComparing(SetEntry::sessionId)
          .thenComparing(SetEntry::setIndex);

  private final SessionReader sessions;
  private final ExerciseVisibility visibility;
  private final TopSetWeightMetric topSetWeightMetric;
  private final TotalVolumeMetric totalVolumeMetric;
  private final EstimatedOneRepMaxMetric estimatedOneRepMaxMetric;
  private final DurationMetric durationMetric;
  private final DistanceMetric distanceMetric;

  /**
   * Every personal record the caller has earned, optionally narrowed to one exercise. A null {@code
   * exerciseId} means every exercise with history.
   *
   * <p>A named {@code exerciseId} is checked against {@link ExerciseVisibility#visibleNames} before
   * anything else, exactly as {@link ProgressionService#progression} checks it — same lookup, same
   * {@link ResourceNotFoundException} message ({@code "Exercise not found"}) — so the two analytics
   * routes agree on what an unknown id means. Before this guard existed, an id absent from {@code
   * visibleNames} fell through to {@link SessionReader#eligibleSets}, found no matching sets, and
   * answered an empty list: indistinguishable from a real, trained exercise the caller simply has
   * no records for yet. This is a contract-consistency fix, not a security one — {@code
   * eligibleSets} is already scoped to the caller's own sessions before any visibility check runs,
   * so a foreign id was never distinguishable from an untrained one by result shape alone.
   *
   * <p>A null {@code exerciseId} has nothing to validate up front and is unchanged: every exercise
   * the caller has eligible sets for is still resolved through {@code visibleNames} below, and one
   * absent from that map is silently skipped from the response, not reported — it must not be
   * possible to learn that a stranger's exercise exists by reading your own records.
   */
  @Transactional(readOnly = true)
  public PersonalRecordsResponse records(UUID userId, UUID exerciseId) {
    if (exerciseId != null) {
      requireVisible(userId, exerciseId);
    }
    List<SetEntry> sets = sessions.eligibleSets(userId, exerciseId, null, null);
    if (sets.isEmpty()) {
      return new PersonalRecordsResponse(List.of());
    }

    Map<UUID, List<SetEntry>> byExercise =
        sets.stream()
            .collect(
                Collectors.groupingBy(
                    SetEntry::exerciseId, LinkedHashMap::new, Collectors.toList()));
    Map<UUID, String> names = visibility.visibleNames(userId, byExercise.keySet());

    List<PersonalRecordResponse> items = new ArrayList<>();
    byExercise.forEach(
        (id, exerciseSets) -> {
          String name = names.get(id);
          if (name != null) {
            items.addAll(recordsFor(id, name, exerciseSets));
          }
        });
    return new PersonalRecordsResponse(items);
  }

  /**
   * The upfront visibility check {@link #records} runs only when the caller named one exercise.
   * Deliberately its own single-element {@code visibleNames} call rather than reusing the later
   * {@code byExercise.keySet()} lookup below: that lookup only ever runs after {@code eligibleSets}
   * has already returned rows, which is exactly the round trip this guard exists to short-circuit.
   */
  private void requireVisible(UUID userId, UUID exerciseId) {
    if (!visibility.visibleNames(userId, List.of(exerciseId)).containsKey(exerciseId)) {
      throw new ResourceNotFoundException("Exercise not found");
    }
  }

  /** The six record types for one exercise, in {@link RecordType} order, absent ones dropped. */
  private List<PersonalRecordResponse> recordsFor(
      UUID exerciseId, String name, List<SetEntry> raw) {
    List<SetEntry> ordered = raw.stream().sorted(CHRONOLOGICAL).toList();
    List<PersonalRecordResponse> items = new ArrayList<>();
    maxWeight(exerciseId, name, ordered).ifPresent(items::add);
    maxReps(exerciseId, name, ordered).ifPresent(items::add);
    maxVolume(exerciseId, name, ordered).ifPresent(items::add);
    estimatedOneRepMax(exerciseId, name, ordered).ifPresent(items::add);
    maxDuration(exerciseId, name, ordered).ifPresent(items::add);
    maxDistance(exerciseId, name, ordered).ifPresent(items::add);
    return items;
  }

  /**
   * {@link TopSetWeightMetric#topSet} answers "the best set within one session" and tie-breaks by
   * reps then setIndex to do it — an opinion records must not inherit. A record is the first time
   * you did it, not the set {@code topSet}'s comparator happens to prefer, so this uses {@code
   * topSet} only to learn the winning weight <em>value</em>, then finds the record set
   * independently: the first working set in the already-chronologically-sorted list whose weight
   * equals that value.
   */
  private Optional<PersonalRecordResponse> maxWeight(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    return topSetWeightMetric
        .topSet(ordered)
        .map(SetEntry::weightKg)
        .flatMap(
            maxValue ->
                ordered.stream()
                    .filter(SetEligibility::isWorking)
                    .filter(s -> s.weightKg() != null)
                    .filter(s -> s.weightKg().compareTo(maxValue) == 0)
                    .findFirst())
        .map(s -> responseFor(exerciseId, name, RecordType.MAX_WEIGHT, s.weightKg(), s));
  }

  /**
   * No metric backs this one — it is derived directly from the greatest single-set {@code reps}.
   */
  private Optional<PersonalRecordResponse> maxReps(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    Optional<SetEntry> best =
        ordered.stream()
            .filter(SetEligibility::isWorking)
            .filter(s -> s.reps() != null)
            .max(Comparator.comparing(SetEntry::reps));
    return best.map(
        s -> responseFor(exerciseId, name, RecordType.MAX_REPS, BigDecimal.valueOf(s.reps()), s));
  }

  private Optional<PersonalRecordResponse> estimatedOneRepMax(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    return estimatedOneRepMaxMetric
        .bestSet(ordered)
        .map(
            s ->
                responseFor(
                    exerciseId,
                    name,
                    RecordType.EST_1RM,
                    estimatedOneRepMaxMetric.valueFor(List.of(s)).orElseThrow(),
                    s));
  }

  private Optional<PersonalRecordResponse> maxDuration(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    return durationMetric
        .longestSet(ordered)
        .map(
            s ->
                responseFor(
                    exerciseId,
                    name,
                    RecordType.MAX_DURATION,
                    BigDecimal.valueOf(s.durationSeconds()),
                    s));
  }

  private Optional<PersonalRecordResponse> maxDistance(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    return distanceMetric
        .longestSet(ordered)
        .map(set -> responseFor(exerciseId, name, RecordType.MAX_DISTANCE, set.distanceKm(), set));
  }

  /**
   * The one aggregate: grouped by session rather than folded flat, because the record being
   * measured is a session's total, not a set. {@code producingSet} is null — {@link RecordType}
   * explains why.
   */
  private Optional<PersonalRecordResponse> maxVolume(
      UUID exerciseId, String name, List<SetEntry> ordered) {
    Map<UUID, List<SetEntry>> bySession =
        ordered.stream()
            .collect(
                Collectors.groupingBy(
                    SetEntry::sessionId, LinkedHashMap::new, Collectors.toList()));
    BestSession best = null;
    for (List<SetEntry> sessionSets : bySession.values()) {
      Optional<BigDecimal> volume = totalVolumeMetric.valueFor(sessionSets);
      if (volume.isPresent() && (best == null || volume.get().compareTo(best.volume) > 0)) {
        SetEntry any = sessionSets.get(0);
        best = new BestSession(any.sessionId(), any.performedOn(), volume.get());
      }
    }
    if (best == null) {
      return Optional.empty();
    }
    return Optional.of(
        new PersonalRecordResponse(
            exerciseId,
            name,
            RecordType.MAX_VOLUME,
            best.volume,
            RecordType.MAX_VOLUME.unit(),
            best.performedOn,
            best.sessionId,
            null));
  }

  private PersonalRecordResponse responseFor(
      UUID exerciseId, String name, RecordType type, BigDecimal value, SetEntry set) {
    return new PersonalRecordResponse(
        exerciseId,
        name,
        type,
        value,
        type.unit(),
        set.performedOn(),
        set.sessionId(),
        new ProducingSet(
            set.reps(), set.weightKg(), set.perSide(), set.durationSeconds(), set.distanceKm()));
  }

  private record BestSession(UUID sessionId, LocalDate performedOn, BigDecimal volume) {}
}
