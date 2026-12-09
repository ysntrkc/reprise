package com.reprise.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** No @Email here: a malformed address is a failed login, not a validation error to report. */
public record LoginRequest(@NotBlank @Size(max = 255) String email, @NotBlank String password) {}
