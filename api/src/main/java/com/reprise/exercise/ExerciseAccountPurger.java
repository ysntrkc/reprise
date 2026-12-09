package com.reprise.exercise;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class ExerciseAccountPurger implements AccountPurger {

  private final ExerciseArchiveRepository exercises;

  @Override
  public int order() {
    return 5;
  }

  @Override
  public int purgeUser(UUID userId) {
    int count = exercises.purgeForOwner(userId);
    log.info("userId={} table=exercises rowCount={}", userId, count);
    return count;
  }
}
