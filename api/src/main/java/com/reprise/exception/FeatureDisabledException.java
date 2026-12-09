package com.reprise.exception;

/** The feature is switched off on this server; the request itself was fine. */
public class FeatureDisabledException extends RepriseException {

  public FeatureDisabledException(String message) {
    super(ErrorCode.FEATURE_DISABLED, message);
  }
}
