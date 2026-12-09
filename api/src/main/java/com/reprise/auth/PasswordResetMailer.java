package com.reprise.auth;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.reprise.notification.EmailSender;

import lombok.RequiredArgsConstructor;

/**
 * Lets the recovery message out once the token it names is committed, and not before.
 *
 * <p>The message used to be handed to the mail port inside {@code PasswordResetService}'s
 * transaction. Anything that rolled that transaction back afterwards — a lost connection, a
 * constraint, a caller that wrapped it in one of its own — sent somebody a link that was never
 * valid: they follow it, are refused in the same words a forged link gets (deliberately, so the
 * refusal tells a guesser nothing), and have no way to learn that recovery is broken rather than
 * that they were slow. The row and the message now succeed or fail together.
 *
 * <p>Only in that direction. A commit followed by an SMTP failure still loses the message — {@code
 * EmailSender} is {@code @Async} and reports to the log, and its own javadoc says nothing may make
 * a decision conditional on a send having worked. The remedy is the one it always was: ask for
 * another link.
 *
 * <p><b>Ordering.</b> {@code AFTER_COMMIT} is not dispatched from the {@code afterCommit} round at
 * all: {@code TransactionalApplicationListenerSynchronization$PlatformSynchronization} overrides
 * only {@code beforeCommit} and {@code afterCompletion}, and processes this phase from inside
 * {@code afterCompletion} once the status is committed (checked against the bytecode of spring-tx
 * 6.2.7, as {@code CachingCredentialsChangeTracker} records). So this listener runs strictly after
 * the credential-stamp eviction that class registers for {@code afterCommit}, and cannot widen the
 * window it closed — and it would not even if it were slow, which it is not, because the send is
 * dispatched to another thread. In the {@code afterCompletion} round it sorts after that eviction
 * too: the eviction is {@code HIGHEST_PRECEDENCE} and an unordered transactional listener is {@code
 * LOWEST_PRECEDENCE}. None of it is load-bearing here — {@code requestReset} changes no credential
 * and registers no eviction — but the next {@code AFTER_COMMIT} listener will be written by copying
 * this one.
 *
 * <p>No {@code fallbackExecution}: with no transaction the event is dropped, which is the honest
 * semantic for "send this once the write is durable" and not a silent hazard here — every test in
 * {@code PasswordResetIT} that reads a token out of a message fails if {@code requestReset} stops
 * being transactional.
 */
@Component
@RequiredArgsConstructor
class PasswordResetMailer {

  private final EmailSender emailSender;

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  void send(PasswordResetMailEvent event) {
    emailSender.send(event.to(), event.subject(), event.body());
  }
}
