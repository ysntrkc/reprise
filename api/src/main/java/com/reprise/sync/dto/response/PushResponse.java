package com.reprise.sync.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Both lists in one response. That they coexist is what rules out an all-or-nothing batch: a body
 * carrying applied ids beside conflicts is only meaningful if some mutations committed and others
 * did not.
 */
public record PushResponse(
    List<UUID> applied, List<ConflictResponse> conflicts, Instant serverTime) {}
