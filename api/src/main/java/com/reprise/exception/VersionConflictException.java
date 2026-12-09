package com.reprise.exception;

/** An optimistic-concurrency write lost: the caller's version is stale. */
public class VersionConflictException extends RepriseException {

  private final int serverVersion;

  public VersionConflictException(String message, int serverVersion) {
    super(ErrorCode.VERSION_CONFLICT, message);
    this.serverVersion = serverVersion;
  }

  public int serverVersion() {
    return serverVersion;
  }
}
