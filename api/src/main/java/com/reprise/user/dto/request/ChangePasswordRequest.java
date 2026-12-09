package com.reprise.user.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The current password is required as well as the new one: an access token is a bearer credential,
 * and one that has been stolen must not be enough on its own to lock the owner out.
 *
 * <p>The floor on the replacement is the same twelve characters registration and recovery enforce —
 * a password chosen here is no less of a password.
 */
public record ChangePasswordRequest(
    @NotBlank String currentPassword, @NotBlank @Size(min = 12, max = 200) String newPassword) {}
