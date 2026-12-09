package com.reprise.routine;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class RoutineAccountPurger implements AccountPurger {

  private final RoutineSharePurgeRepository shares;
  private final RoutineExerciseRepository exercises;
  private final RoutineRepository routines;

  @Override
  public int order() {
    return 3;
  }

  @Override
  public int purgeUser(UUID userId) {
    int shareCount = shares.deleteForUser(userId);
    log.info("userId={} table=routine_shares rowCount={}", userId, shareCount);
    routines.clearForeignOrigins(userId);
    int clearedPlaces = routines.clearForeignPlaces(userId);
    log.info("userId={} table=routines.place_id rowCount={}", userId, clearedPlaces);
    int exerciseCount = exercises.purgeForOwner(userId);
    log.info("userId={} table=routine_exercises rowCount={}", userId, exerciseCount);
    int routineCount = routines.purgeForOwner(userId);
    log.info("userId={} table=routines rowCount={}", userId, routineCount);
    return shareCount + exerciseCount + routineCount;
  }
}
