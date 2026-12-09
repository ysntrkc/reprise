package com.reprise.place.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.reprise.place.PlaceMode;
import com.reprise.place.dto.RackEntryDto;

/**
 * A place as the wire sees it — the sync feed's live-row payload and, from Task 7, {@code
 * GET}/{@code POST}/{@code PATCH /places}'s own response. {@code clientUpdatedAt} is nullable: a
 * place seeded server-side (registration, the V16 backfill) has never been touched by a client and
 * carries none. {@code equipment} is nullable the same way: a place nobody has described carries
 * none, and {@code Place}'s own javadoc records why that reaches the client as an absent key rather
 * than a null one.
 */
public record PlaceResponse(
    UUID id,
    String name,
    boolean archived,
    PlaceMode mode,
    List<RackEntryDto> equipment,
    Integer version,
    Instant updatedAt,
    Instant clientUpdatedAt) {}
