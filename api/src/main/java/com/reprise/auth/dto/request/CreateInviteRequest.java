package com.reprise.auth.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** {@code email} is optional; when present only that address may redeem the invite. */
public record CreateInviteRequest(
    @Email @Size(max = 255) String email, @Min(1) @Max(365) int expiresInDays) {}
