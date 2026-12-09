package com.reprise.session;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class SessionAccountPurger implements AccountPurger {

  private final ExerciseSetRepository sets;
  private final SessionExerciseRepository exercises;
  private final WorkoutSessionRepository sessions;

  @Override
  public int order() {
    return 2;
  }

  @Override
  public int purgeUser(UUID userId) {
    int setCount = sets.purgeForUser(userId);
    log.info("userId={} table=exercise_sets rowCount={}", userId, setCount);
    int exerciseCount = exercises.purgeForUser(userId);
    log.info("userId={} table=session_exercises rowCount={}", userId, exerciseCount);
    int clearedPlaces = sessions.clearForeignPlaces(userId);
    log.info("userId={} table=workout_sessions.place_id rowCount={}", userId, clearedPlaces);
    int sessionCount = sessions.purgeForUser(userId);
    log.info("userId={} table=workout_sessions rowCount={}", userId, sessionCount);
    return setCount + exerciseCount + sessionCount;
  }
}
