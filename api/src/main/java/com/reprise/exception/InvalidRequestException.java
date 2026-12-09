package com.reprise.exception;

/** The request itself is malformed or carries an unrecognised parameter. */
public class InvalidRequestException extends RepriseException {

  public InvalidRequestException(String message) {
    super(ErrorCode.VALIDATION_FAILED, message);
  }
}
