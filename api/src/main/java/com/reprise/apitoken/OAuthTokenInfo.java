package com.reprise.apitoken;

import java.time.Instant;

/**
 * What {@code /api-tokens/current} reports for an OAuth access token: the client and the expiry.
 */
public record OAuthTokenInfo(String clientName, String tokenPrefix, Instant expiresAt) {}
