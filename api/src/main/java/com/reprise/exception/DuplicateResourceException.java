package com.reprise.exception;

/** The request would create a resource that already exists. */
public class DuplicateResourceException extends RepriseException {

  public DuplicateResourceException(String message) {
    super(ErrorCode.DUPLICATE_RESOURCE, message);
  }
}
