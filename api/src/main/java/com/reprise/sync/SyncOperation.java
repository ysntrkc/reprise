package com.reprise.sync;

/** What a pushed mutation does to its target. */
public enum SyncOperation {
  /** Create the row, or replace it whole. The payload is the aggregate. */
  UPSERT,
  /** Soft-delete the row, tombstoning its children with it. Carries no payload. */
  DELETE
}
