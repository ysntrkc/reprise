package com.reprise.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Used by both refresh and logout: each presents the token whose family it acts on.
 *
 * <p>The bound is a guard, not a format check — an issued token is 43 characters — so an oversized
 * body is refused before anything hashes it, while a wrong-but-plausible value still reaches the
 * single refusal every unusable token receives.
 */
public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {}
