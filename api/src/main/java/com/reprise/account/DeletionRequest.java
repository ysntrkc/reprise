package com.reprise.account;

import jakarta.validation.constraints.NotBlank;

/**
 * Request payload for scheduling account deletion.
 *
 * <p>The current password is required: an access token is a bearer credential and one that has been
 * stolen must not be enough on its own to delete an account.
 */
record DeletionRequest(@NotBlank String currentPassword) {}
