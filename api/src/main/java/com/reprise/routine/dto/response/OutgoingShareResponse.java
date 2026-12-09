package com.reprise.routine.dto.response;

import java.time.Instant;
import java.util.UUID;

import com.reprise.routine.RoutineShareStatus;

public record OutgoingShareResponse(
    UUID id,
    Kind kind,
    RoutineShareStatus status,
    SharePerson recipient,
    boolean reusable,
    Instant expiresAt,
    int acceptedCount,
    Instant createdAt) {
  public enum Kind {
    EMAIL,
    LINK
  }
}
