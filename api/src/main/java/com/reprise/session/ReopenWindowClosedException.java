package com.reprise.session;

import com.reprise.exception.BusinessRuleException;

/**
 * BR-03's window refusal, on every path that can reopen a session: {@code /reopen}, {@code PUT},
 * sync replace and import. A {@link BusinessRuleException}, so REST answers 422 {@code
 * BUSINESS_RULE_VIOLATION} through the existing handler; its own type exists so {@code
 * SessionSyncHandler} can answer {@code REOPEN_WINDOW_CLOSED} with both copies instead of the
 * {@code MALFORMED} every other business rule earns — the refused payload may hold a whole workout,
 * and a dead letter keeps it only as text.
 */
final class ReopenWindowClosedException extends BusinessRuleException {

  static final String MESSAGE = "Session can only be reopened within 48 hours of completion";

  ReopenWindowClosedException() {
    super(MESSAGE);
  }
}
