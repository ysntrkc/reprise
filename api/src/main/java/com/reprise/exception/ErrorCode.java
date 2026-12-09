package com.reprise.exception;

import java.util.Locale;

/** Stable, client-facing error identifiers. The wire value is the constant name. */
public enum ErrorCode {
  VALIDATION_FAILED(400, "Validation failed"),
  UNAUTHENTICATED(401, "Unauthenticated"),
  CURRENT_PASSWORD_INCORRECT(403, "Current password incorrect"),
  INSUFFICIENT_SCOPE(403, "Insufficient scope"),
  FEATURE_DISABLED(403, "Feature disabled"),
  RESOURCE_NOT_FOUND(404, "Resource not found"),
  SHARE_NOT_AVAILABLE(404, "Share not available"),
  VERSION_CONFLICT(409, "Version conflict"),
  DUPLICATE_RESOURCE(409, "Duplicate resource"),
  BUSINESS_RULE_VIOLATION(422, "Business rule violation"),
  PER_SET_TARGETS_UNSUPPORTED(422, "Per-set targets unsupported"),
  CANNOT_ACCEPT_OWN_SHARE(422, "Cannot accept own share"),
  RATE_LIMITED(429, "Rate limited"),
  INTERNAL_ERROR(500, "Internal error"),
  FIELD_DECRYPTION_FAILED(500, "Field decryption failed");

  private static final String TYPE_PREFIX = "https://reprise.io/errors/";

  private final int status;
  private final String title;

  ErrorCode(int status, String title) {
    this.status = status;
    this.title = title;
  }

  public int status() {
    return status;
  }

  public String title() {
    return title;
  }

  public String type() {
    return TYPE_PREFIX + name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}
