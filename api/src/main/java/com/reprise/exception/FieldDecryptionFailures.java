package com.reprise.exception;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ProblemDetail;

import com.reprise.security.crypto.FieldDecryptionException;

final class FieldDecryptionFailures {

  private static final Logger LOG = LoggerFactory.getLogger(FieldDecryptionFailures.class);
  private static final String DETAIL = "An encrypted field could not be read";

  private FieldDecryptionFailures() {}

  static boolean matches(Throwable failure) {
    return FieldDecryptionException.inCauseChain(failure);
  }

  static ProblemDetail problem(HttpServletRequest request) {
    LOG.error("Encrypted field could not be read on {}", request.getRequestURI());
    return ProblemDetailsFactory.of(
        ErrorCode.FIELD_DECRYPTION_FAILED, DETAIL, request.getRequestURI());
  }
}
