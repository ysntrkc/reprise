package com.reprise.exception;

/**
 * A refused re-check of the caller's own password by an authenticated caller. This is 403 rather
 * than 401 because clients read 401 as an expired token and would refresh, retry, and sign out.
 */
public class IncorrectCurrentPasswordException extends RepriseException {

  public IncorrectCurrentPasswordException(String message) {
    super(ErrorCode.CURRENT_PASSWORD_INCORRECT, message);
  }
}
