package com.reprise.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A browser's {@code PushSubscription.toJSON()}. The endpoint and keys are checked by {@link
 * PushSubscriptionService}, not here: the rules say who the server will send to.
 */
record CreateSubscriptionRequest(
    @NotBlank @Size(max = 2048) String endpoint,
    @NotNull @Valid SubscriptionKeys keys,
    @Size(max = 255) String userAgent) {}
