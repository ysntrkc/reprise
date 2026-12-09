package com.reprise.sync;

/**
 * The entity types the change feed carries. Every type is pullable; {@link #pushable()} is the one
 * axis on which they differ.
 *
 * <p>The split is not a policy choice layered over the schema — it is the schema. {@code
 * client_updated_at} exists on {@code routines}, {@code workout_sessions}, {@code places}, {@code
 * symptom_entries} and {@code symptom_issues}: the five aggregate roots a client mutates offline. A
 * new gym is exactly the thing you name while standing in it with no signal, and a symptom is
 * logged in the moment it is felt. {@code exercises} carries {@code version} and {@code deleted_at}
 * so its edits and tombstones reach a device, but no column for a client's own mutation time,
 * because no client makes one: a custom exercise is created online through {@code POST /exercises}.
 *
 * <p>Enforced here rather than in each handler so that a second implementation of the rule cannot
 * drift from the first. {@code SyncService} refuses an unpushable type before resolving a handler.
 */
public enum SyncEntityType {
  WORKOUT_SESSION(true),
  ROUTINE(true),
  EXERCISE(false),
  PLACE(true),
  SYMPTOM_ENTRY(true),
  SYMPTOM_ISSUE(true);

  private final boolean pushable;

  SyncEntityType(boolean pushable) {
    this.pushable = pushable;
  }

  public boolean pushable() {
    return pushable;
  }
}
