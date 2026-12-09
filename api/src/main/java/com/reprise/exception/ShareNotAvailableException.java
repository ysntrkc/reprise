package com.reprise.exception;

/**
 * Every dead share: unknown, expired, revoked, declined, spent, another's, or a deleted routine.
 * One answer (spec §5).
 */
public class ShareNotAvailableException extends RepriseException {

  public ShareNotAvailableException() {
    super(ErrorCode.SHARE_NOT_AVAILABLE, "This share is no longer available.");
  }
}
