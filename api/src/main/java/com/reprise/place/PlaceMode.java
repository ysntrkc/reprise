package com.reprise.place;

/**
 * Whether a place has had its equipment described. Stored rather than derived: screen 08 renders a
 * described place with no entries differently from one that was never opened, and a nullness check
 * on {@code equipment} cannot tell them apart.
 */
public enum PlaceMode {
  INFERRED,
  DESCRIBED
}
