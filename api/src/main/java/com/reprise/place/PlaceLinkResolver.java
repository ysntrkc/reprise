package com.reprise.place;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Resolves an optional place link for the authenticated owner. Null needs no lookup. The query
 * accepts archived places because historical sessions and routines retain their place links. Absent
 * and foreign IDs produce the same refusal, without revealing which case occurred.
 *
 * <p>This exception is separate from FieldViolationException: the existing session and routine sync
 * handlers classify that exception as MALFORMED, which the client dead-letters. A place create can
 * still be queued when its session or routine reaches push. Letting PlaceLinkException escape those
 * handlers reaches SyncService's APPLY_FAILED catch and keeps the aggregate queued for retry. REST
 * maps it to a field-level 400.
 */
@Component
@RequiredArgsConstructor
public class PlaceLinkResolver {

  private final PlaceRepository places;

  public UUID resolve(UUID ownerId, UUID placeId) {
    if (placeId == null) {
      return null;
    }
    if (!places.existsByIdAndOwnerId(placeId, ownerId)) {
      throw new PlaceLinkException();
    }
    return placeId;
  }

  /** Historical imports may link an exact owner-scoped name, but never choose among duplicates. */
  public Map<String, UUID> uniqueNames(UUID ownerId) {
    return places.findArchiveRoots(ownerId).stream()
        .collect(Collectors.groupingBy(Place::getName))
        .entrySet()
        .stream()
        .filter(entry -> entry.getValue().size() == 1)
        .collect(
            Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue().getFirst().getId()));
  }
}
