package com.reprise.oauth;

/**
 * A client could not be verified. The message is human-facing and shown as plain text on the
 * authorize page, so it never carries a token, a code or a document body.
 */
class UntrustedClientException extends RuntimeException {

  UntrustedClientException(String humanMessage) {
    super(humanMessage);
  }
}
