package com.reprise.oauth.dto;

import java.time.Instant;
import java.util.List;

/** What the consent screen shows about a pending authorize request. */
public record AuthorizationRequestResponse(
    String clientName,
    String clientHost,
    String redirectHost,
    boolean loopback,
    List<String> requestedScopes,
    List<String> unavailableScopes,
    Instant expiresAt) {}
