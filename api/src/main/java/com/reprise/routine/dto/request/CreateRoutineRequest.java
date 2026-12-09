package com.reprise.routine.dto.request;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Creates a routine together with its whole exercise list.
 *
 * <p>{@code id} is mandatory, where the catalogue's create leaves it optional and mints one when it
 * is absent. The difference is the children: every entry carries a client-assigned id of its own,
 * so a server-minted parent beside client-named children would split ownership of one aggregate's
 * identity between the two sides. The cost is real and small — a client with no offline life, an
 * assistant holding an API token or curl, has to generate a UUIDv7 rather than be given one.
 *
 * <p>{@code clientUpdatedAt} is the client's own mutation time and is stored as sent. Nothing reads
 * it until the sync sub-project, and it is the value conflict resolution will compare — a server
 * instant substituted here would resolve every later conflict the wrong way round.
 *
 * <p>{@code archived} and {@code originRoutineId} are not accepted: a new routine is active, and
 * the origin is set only by {@code RoutineService.duplicate}. The server owns both.
 */
public record CreateRoutineRequest(
    @NotNull UUID id,
    @NotBlank @Size(max = 120) String name,
    String description,
    UUID placeId,
    Instant clientUpdatedAt,
    @Valid @Size(max = RoutineExerciseFields.MAX_PER_ROUTINE)
        List<RoutineExerciseFields> exercises) {

  /**
   * An absent list means a routine with no exercises yet, not a malformed request — the client
   * fills it in later. Normalised here so the service never holds a null it would have to re-check,
   * and so the {@code @Size} bound is applied to the value the service will actually see.
   */
  public CreateRoutineRequest {
    exercises = exercises == null ? List.of() : exercises;
  }
}
