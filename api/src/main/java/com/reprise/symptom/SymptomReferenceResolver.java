package com.reprise.symptom;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class SymptomReferenceResolver {

  private final SessionReader sessions;
  private final ExerciseVisibility exercises;
  private final SymptomIssueRepository issues;

  boolean resolves(UUID userId, UUID relatedSessionId, UUID relatedExerciseId, UUID issueId) {
    return (relatedSessionId == null || sessions.ownsIncludingDeleted(userId, relatedSessionId))
        && (relatedExerciseId == null
            || exercises.isVisibleIncludingDeleted(userId, relatedExerciseId))
        && (issueId == null || issues.existsByIdAndUserId(issueId, userId));
  }
}
