package com.reprise.apitoken;

import java.util.Set;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Request payload for creating a new personal API token.
 *
 * <p>{@code expiresInDays} is optional (1 to 365, default 90). {@code name} is trimmed and
 * validated to 1–80 characters. {@code scopes} must be non-empty and specify supported scopes
 * (symptom scopes are accepted on a personal token; OAuth never grants them).
 */
record CreateApiTokenRequest(
    @NotBlank String name,
    @NotEmpty
        @ArraySchema(
            schema =
                @Schema(
                    allowableValues = {
                      "exercises:read",
                      "exercises:write",
                      "sessions:read",
                      "sessions:write",
                      "routines:read",
                      "routines:write",
                      "measurements:read",
                      "measurements:write",
                      "symptoms:read",
                      "symptoms:write",
                      "analytics:read",
                      "places:read"
                    }))
        Set<ApiScope> scopes,
    @Min(1) @Max(365) Integer expiresInDays) {}
