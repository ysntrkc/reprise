package com.reprise.notification;

import java.time.Instant;
import java.util.UUID;

record SubscriptionSummaryResponse(
    UUID id, String label, Instant createdAt, Instant lastSuccessAt) {}
