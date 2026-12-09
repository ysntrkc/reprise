package com.reprise.analytics;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.analytics.dto.response.TrainingSummaryResponse;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SummarySet;

import lombok.RequiredArgsConstructor;

/** Reads the caller's training history without writing analytics or domain data. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class TrainingSummaryService {
  private final SessionReader sessions;
  private final ExerciseVisibility visibility;

  TrainingSummaryResponse summary(UUID userId, LocalDate from, LocalDate to) {
    var dates = sessions.completedSessionDates(userId, from, to);
    var sets = sessions.summarySets(userId, from, to);
    var ids =
        sets.stream()
            .map(SummarySet::exerciseId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    var muscles = visibility.muscles(userId, ids);
    var names = visibility.namesIncludingDeleted(userId, ids);
    return TrainingSummaryCalculator.compute(from, to, dates, sets, muscles, names);
  }
}
