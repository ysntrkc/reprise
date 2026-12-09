package com.reprise.exception;

/**
 * Credentials are missing, malformed or wrong. The message is deliberately generic at every call
 * site: distinguishing "no such account" from "wrong password" enumerates accounts.
 */
public class UnauthenticatedException extends RepriseException {

  public UnauthenticatedException(String message) {
    super(ErrorCode.UNAUTHENTICATED, message);
  }
}
