package com.reprise.oauth;

/** An RFC 6749 token-endpoint error; {@code status} is 400, or 401 for {@code invalid_client}. */
class OAuthTokenException extends RuntimeException {

  private final String error;
  private final String description;
  private final int status;

  OAuthTokenException(String error, String description, int status) {
    super(error + ": " + description);
    this.error = error;
    this.description = description;
    this.status = status;
  }

  String error() {
    return error;
  }

  String description() {
    return description;
  }

  int status() {
    return status;
  }

  static OAuthTokenException invalidGrant(String description) {
    return new OAuthTokenException("invalid_grant", description, 400);
  }
}
