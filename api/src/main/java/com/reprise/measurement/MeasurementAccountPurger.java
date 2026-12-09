package com.reprise.measurement;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class MeasurementAccountPurger implements AccountPurger {

  private final BodyMeasurementRepository measurements;

  @Override
  public int order() {
    return 4;
  }

  @Override
  public int purgeUser(UUID userId) {
    int count = measurements.purgeForUser(userId);
    log.info("userId={} table=body_measurements rowCount={}", userId, count);
    return count;
  }
}
