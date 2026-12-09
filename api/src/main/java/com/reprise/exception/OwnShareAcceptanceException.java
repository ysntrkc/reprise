package com.reprise.exception;

public class OwnShareAcceptanceException extends RepriseException {

  public OwnShareAcceptanceException() {
    super(ErrorCode.CANNOT_ACCEPT_OWN_SHARE, "You cannot accept your own share.");
  }
}
