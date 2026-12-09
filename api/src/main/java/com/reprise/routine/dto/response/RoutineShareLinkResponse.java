package com.reprise.routine.dto.response;

import java.time.Instant;
import java.util.UUID;

public record RoutineShareLinkResponse(UUID id, String url, Instant expiresAt, boolean reusable) {}
