package com.reprise.oauth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The RFC 6749 section 5.1 success body. */
public record TokenResponse(
    @JsonProperty("access_token") String accessToken,
    @JsonProperty("token_type") String tokenType,
    @JsonProperty("expires_in") long expiresIn,
    @JsonProperty("refresh_token") String refreshToken,
    @JsonProperty("scope") String scope) {}
