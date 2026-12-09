package com.reprise.exception;

/** An older full-replace payload cannot safely represent the routine it would overwrite. */
public class PerSetTargetsUnsupportedException extends RepriseException {

  public PerSetTargetsUnsupportedException() {
    super(
        ErrorCode.PER_SET_TARGETS_UNSUPPORTED,
        "This routine has per-set targets; update it with a per-set-aware client.");
  }
}
