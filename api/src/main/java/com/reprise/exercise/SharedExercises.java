package com.reprise.exercise;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface SharedExercises {

  /**
   * Exercises the owner's routine may name: catalogue rows and the owner's own rows, tombstoned
   * included. Any other id is absent. Empty input → empty map, no query.
   */
  Map<UUID, SharedExercise> describe(UUID ownerId, Collection<UUID> exerciseIds);

  /**
   * The id the recipient's copy references: the same catalogue id while it is live; for a custom
   * exercise the recipient's own live one with the same normalised name, else a new copy. Empty for
   * a catalogue row that is no longer live — the caller falls back to a by-name entry (R4).
   */
  Optional<UUID> adopt(UUID recipientId, SharedExercise exercise);
}
