package com.reprise.sync.dto.request;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A batch of local mutations. {@code clientId} identifies the device, so a future feed can tell a
 * client its own echo from another device's change; nothing reads it yet.
 *
 * <p>{@link #MAX_MUTATIONS} is BR-09. It is a bound on one request, not on a sync: a client with
 * more sends more requests, and the per-mutation transaction boundary means a truncated batch still
 * leaves everything it did send durable.
 */
public record PushRequest(
    @NotNull UUID clientId,
    @NotEmpty @Size(max = PushRequest.MAX_MUTATIONS) @Valid List<MutationRequest> mutations) {

  public static final int MAX_MUTATIONS = 500;
}
