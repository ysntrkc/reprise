package com.reprise.importer.dto.request;

/**
 * What to do with one exercise name the upload carries and the catalogue could not resolve.
 *
 * <p>{@link #SKIP} is not a convenience: without it, one unrecognised name would block a whole
 * file.
 */
public enum NameAction {
  /** Use an existing exercise the caller may reference. */
  LINK,
  /** Create it as the caller's own custom exercise, once, and use it for every row. */
  CREATE,
  /** Drop every row naming it, and say how many were dropped. */
  SKIP
}
