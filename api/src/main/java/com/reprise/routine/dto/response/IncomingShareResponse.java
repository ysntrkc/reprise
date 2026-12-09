package com.reprise.routine.dto.response;

import java.time.Instant;
import java.util.UUID;

public record IncomingShareResponse(
    UUID id, String routineName, SharePerson sharedBy, int exerciseCount, Instant createdAt) {}
