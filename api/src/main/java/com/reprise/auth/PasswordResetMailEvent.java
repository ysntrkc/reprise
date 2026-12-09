package com.reprise.auth;

/**
 * A recovery message that has been composed but must not leave until the transaction that issued
 * its token has committed. Published by {@code PasswordResetService}, dispatched by {@link
 * PasswordResetMailer}.
 *
 * <p>It carries the finished message rather than the fact ("a reset was requested for this
 * account") on purpose: composing it needs the raw token, which exists only inside the issuing
 * method and is deliberately not stored anywhere the listener could read it back. The service
 * therefore keeps deciding what the mail says, and the listener decides only when it goes.
 */
record PasswordResetMailEvent(String to, String subject, String body) {

  /**
   * Neither the recipient nor the body, and written out because a record's generated {@code
   * toString()} would print both. The body holds a live single-use reset link (constraint 17) and
   * Requirements 4.4 keeps email addresses out of logs at any level.
   *
   * <p>The path is narrow and worth stating exactly, because an earlier version of this sentence
   * described a wider one. {@code ApplicationListenerMethodAdapter.getInvocationErrorMessage}
   * really does append every resolved argument as {@code [value=…]} through {@code
   * StringBuilder.append(Object)}, i.e. through this method. But it is <em>not</em> reached for the
   * ordinary failure: {@code doInvoke} unwraps an {@code InvocationTargetException} and, when the
   * target is a {@code RuntimeException} — a {@code MailException}, a {@code TaskRejectedException}
   * — rethrows it bare. The message is built only for an argument-binding {@code
   * IllegalArgumentException}, an {@code IllegalAccessException}, a target-bean mismatch, or a
   * <em>checked</em> target exception, and it then becomes the message of a thrown {@code
   * IllegalStateException} or {@code UndeclaredThrowableException} rather than something that class
   * logs — here it would be logged one frame out, by {@code
   * TransactionSynchronizationUtils.invokeAfterCompletion}, which catches {@code Throwable}.
   *
   * <p>Narrow is not never, and the cost of the redaction is one format string, so it stays. Read
   * out of the bytecode of spring-context 6.2.7 both times; the first reading was the part that was
   * wrong.
   */
  @Override
  public String toString() {
    return "PasswordResetMailEvent[subject=%s, recipient and body redacted]".formatted(subject);
  }
}
