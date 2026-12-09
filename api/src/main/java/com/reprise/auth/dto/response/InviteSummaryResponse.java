package com.reprise.auth.dto.response;

import java.time.Instant;
import java.util.UUID;

/** The listing view: state without the credential. */
public record InviteSummaryResponse(
    UUID id, String email, Instant expiresAt, Instant acceptedAt, Instant createdAt) {}
