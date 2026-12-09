package com.reprise.auth.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank @Size(max = 120) String inviteCode,
    @NotBlank @Email @Size(max = 255) String email,
    // 12 characters, no composition rules: length beats a mandatory punctuation mark.
    @NotBlank @Size(min = 12, max = 200) String password,
    @NotBlank @Size(max = 80) String displayName) {}
