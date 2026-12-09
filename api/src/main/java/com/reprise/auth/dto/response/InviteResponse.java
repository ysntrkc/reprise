package com.reprise.auth.dto.response;

import java.time.Instant;
import java.util.UUID;

/** Carries the raw code. Returned once, on creation, and never retrievable again. */
public record InviteResponse(UUID id, String code, String email, Instant expiresAt) {}
