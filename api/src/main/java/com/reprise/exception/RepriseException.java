package com.reprise.exception;

/** Base of every error the domain raises deliberately. */
public abstract class RepriseException extends RuntimeException {

  private final transient ErrorCode errorCode;

  protected RepriseException(ErrorCode errorCode, String message) {
    super(message);
    this.errorCode = errorCode;
  }

  public ErrorCode errorCode() {
    return errorCode;
  }
}
