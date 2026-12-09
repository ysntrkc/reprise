package com.reprise.account;

import java.time.Instant;
import java.util.UUID;

/**
 * An event published when an account deletion is scheduled or cancelled. Handled after transaction
 * commit to notify the user via email.
 */
record DeletionNotice(UUID userId, String email, Instant scheduledFor, boolean cancelled) {

  @Override
  public String toString() {
    return "DeletionNotice[userId="
        + userId
        + ", scheduledFor="
        + scheduledFor
        + ", cancelled="
        + cancelled
        + ", email redacted]";
  }
}
