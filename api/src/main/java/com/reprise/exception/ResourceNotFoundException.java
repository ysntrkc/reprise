package com.reprise.exception;

/** The requested resource does not exist, or is not visible to the caller. */
public class ResourceNotFoundException extends RepriseException {

  public ResourceNotFoundException(String message) {
    super(ErrorCode.RESOURCE_NOT_FOUND, message);
  }
}
