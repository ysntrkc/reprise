package com.reprise.fixture;

import java.util.UUID;

/** A user row {@link TestDataFixture#user()} has already committed to the database. */
public final class UserFixture {

  private final UUID id;

  UserFixture(UUID id) {
    this.id = id;
  }

  public UUID id() {
    return id;
  }
}
