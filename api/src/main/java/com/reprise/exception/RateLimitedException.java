package com.reprise.exception;

/** Too many attempts. Carries how long the caller must wait, for the Retry-After header. */
public class RateLimitedException extends RepriseException {

  private final long retryAfterSeconds;

  public RateLimitedException(long retryAfterSeconds) {
    super(ErrorCode.RATE_LIMITED, "Too many attempts. Try again later.");
    this.retryAfterSeconds = retryAfterSeconds;
  }

  public long retryAfterSeconds() {
    return retryAfterSeconds;
  }
}
