package com.reprise.exception;

/** The caller is authenticated but lacks the scope for this operation. */
public class ForbiddenOperationException extends RepriseException {

  public ForbiddenOperationException(String message) {
    super(ErrorCode.INSUFFICIENT_SCOPE, message);
  }
}
