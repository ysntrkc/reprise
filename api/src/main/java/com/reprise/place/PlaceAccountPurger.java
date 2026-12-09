package com.reprise.place;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class PlaceAccountPurger implements AccountPurger {

  private final PlaceRepository places;

  @Override
  public int order() {
    return 6;
  }

  @Override
  public int purgeUser(UUID userId) {
    int count = places.purgeForOwner(userId);
    log.info("userId={} table=places rowCount={}", userId, count);
    return count;
  }
}
