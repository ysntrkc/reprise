package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exercise.ExerciseMuscles;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SummarySet;

@ExtendWith(MockitoExtension.class)
class TrainingSummaryServiceTest {
  @Mock private SessionReader sessions;
  @Mock private ExerciseVisibility visibility;
  @InjectMocks private TrainingSummaryService service;

  @Test
  void should_scopeReadsAndReturnCalculation_when_historyContainsKeyedAndFreeTextSets() {
    // Given
    var user = UUID.randomUUID();
    var exercise = UUID.randomUUID();
    var deleted = UUID.randomUUID();
    var session = UUID.randomUUID();
    var from = LocalDate.of(2026, 9, 1);
    var to = LocalDate.of(2026, 9, 7);
    var dates = List.of(from, to);
    var sets =
        List.of(
            new SummarySet(session, exercise, "STRENGTH", "WORKING"),
            new SummarySet(session, exercise, "STRENGTH", "WARMUP"),
            new SummarySet(session, deleted, "STRENGTH", "WORKING"),
            new SummarySet(session, null, "STRENGTH", "WORKING"));
    var ids = Set.of(exercise, deleted);
    var muscles = Map.of(exercise, new ExerciseMuscles(List.of("chest"), List.of()));
    var names = Map.of(exercise, "Press", deleted, "Old press");
    when(sessions.completedSessionDates(user, from, to)).thenReturn(dates);
    when(sessions.summarySets(user, from, to)).thenReturn(sets);
    when(visibility.muscles(user, ids)).thenReturn(muscles);
    when(visibility.namesIncludingDeleted(user, ids)).thenReturn(names);
    // When
    var result = service.summary(user, from, to);
    // Then
    assertThat(result)
        .isEqualTo(TrainingSummaryCalculator.compute(from, to, dates, sets, muscles, names));
    verify(sessions).completedSessionDates(user, from, to);
    verify(sessions).summarySets(user, from, to);
    verify(visibility).muscles(user, ids);
    verify(visibility).namesIncludingDeleted(user, ids);
  }

  @Test
  void should_returnEmptySummary_when_noHistoryExists() {
    // Given
    var user = UUID.randomUUID();
    var date = LocalDate.of(2026, 9, 6);
    when(sessions.completedSessionDates(user, date, date)).thenReturn(List.of());
    when(sessions.summarySets(user, date, date)).thenReturn(List.of());
    when(visibility.muscles(user, Set.of())).thenReturn(Map.of());
    when(visibility.namesIncludingDeleted(user, Set.of())).thenReturn(Map.of());
    // When
    var result = service.summary(user, date, date);
    // Then
    assertThat(result)
        .isEqualTo(
            TrainingSummaryCalculator.compute(
                date, date, List.of(), List.of(), Map.of(), Map.of()));
  }
}
