package com.reprise.exception;

/** The request is well formed but violates a domain rule. */
public class BusinessRuleException extends RepriseException {

  public BusinessRuleException(String message) {
    super(ErrorCode.BUSINESS_RULE_VIOLATION, message);
  }
}
