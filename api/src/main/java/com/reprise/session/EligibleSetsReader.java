package com.reprise.session;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.reprise.session.dto.response.SetEntry;

/**
 * {@code SessionReader.eligibleSets}'s own reader, extracted for the reason {@link
 * SessionPageReader} and {@link SessionDetailAssembler} already were: {@link WorkoutSessionService}
 * sits under Checkstyle's {@code FileLength max=300}.
 *
 * <p><b>The method is {@code static}, and the repository arrives as a parameter</b>, for the
 * identical reason {@link SessionPageReader#list} does: it keeps {@code WorkoutSessionService}'s
 * own constructor unchanged, so adding this collaborator touches no test file that builds one by
 * hand.
 *
 * <p>Mechanism and the five predicates that carry rulings rather than housekeeping live on {@link
 * WorkoutSessionRepository#findEligibleSets}, the query this reader only maps.
 */
final class EligibleSetsReader {

  private EligibleSetsReader() {}

  static List<SetEntry> read(
      WorkoutSessionRepository workoutSessionRepository,
      UUID userId,
      UUID exerciseId,
      LocalDate from,
      LocalDate to) {
    return workoutSessionRepository.findEligibleSets(userId, exerciseId, from, to).stream()
        .map(EligibleSetsReader::toEntry)
        .toList();
  }

  private static SetEntry toEntry(SetRow row) {
    return new SetEntry(
        row.getExerciseId(),
        row.getSessionId(),
        row.getPerformedOn(),
        row.getSetType(),
        row.getReps(),
        row.getWeightKg(),
        row.getPerSide(),
        row.getDurationSeconds(),
        row.getDistanceKm(),
        row.getSetIndex());
  }
}
