package com.reprise.user;

import java.time.Instant;

/**
 * Sets what production sets only through {@link CredentialsChangeRecorder}.
 *
 * <p>Lives in {@code com.reprise.user} rather than in {@code com.reprise.fixture} with the other
 * fixtures, and has to: {@code User.setCredentialsChangedAt} is package-private precisely so that
 * no main-code caller can stamp the column without arranging the cache eviction that goes with it,
 * and a test in {@code com.reprise.auth} building an account still needs to say when its credential
 * was set. Public so those tests can reach it, one method wide so it stays obvious that this is the
 * only door.
 */
public final class TestUsers {

  private TestUsers() {}

  public static void stampCredentials(User user, Instant at) {
    user.setCredentialsChangedAt(at);
  }
}
