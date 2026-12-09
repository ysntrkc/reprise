package com.reprise.notification;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The {@code keys} object of a browser's subscription. A top-level record rather than one nested in
 * the request, so its OpenAPI schema is named for what it is and not just {@code Keys}.
 */
record SubscriptionKeys(
    @NotBlank @Size(max = 256) String p256dh, @NotBlank @Size(max = 256) String auth) {}
