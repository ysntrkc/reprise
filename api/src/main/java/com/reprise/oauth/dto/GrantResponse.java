package com.reprise.oauth.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One connected assistant as Settings lists it; scopes are sorted wire names. */
public record GrantResponse(
    UUID id,
    String clientName,
    String clientHost,
    List<String> scopes,
    Instant createdAt,
    Instant lastUsedAt) {}
