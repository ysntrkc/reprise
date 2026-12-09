package com.reprise.session.dto.response;

import java.util.UUID;

/**
 * One completed live set for the training summary, including warm-ups and cardio. {@code
 * exerciseId} is nullable for a free-text entry; the consumer decides which sets to attribute.
 */
public record SummarySet(UUID sessionId, UUID exerciseId, String kind, String setType) {}
