package com.reprise.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
    @NotBlank @Size(max = 200) String token,
    @NotBlank @Size(min = 12, max = 200) String newPassword) {}
