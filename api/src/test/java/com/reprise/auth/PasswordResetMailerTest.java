package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.reprise.notification.EmailSender;

@ExtendWith(MockitoExtension.class)
class PasswordResetMailerTest {

  private static final String TO = "ada@example.com";
  private static final String SUBJECT = "Reset your Reprise password";
  private static final String BODY = "…\n\nhttps://app.reprise.io/reset-password?token=abc";

  @Mock private EmailSender emailSender;

  @Test
  void should_handTheMessageToTheMailPortUnchanged_when_theEventArrives() {
    // given / when
    new PasswordResetMailer(emailSender).send(new PasswordResetMailEvent(TO, SUBJECT, BODY));

    // then
    verify(emailSender).send(TO, SUBJECT, BODY);
  }

  @Test
  void should_waitForTheCommit_when_theListenerIsRegistered() throws Exception {
    // given: the phase is the whole point of this class, and it is an annotation attribute —
    // nothing about calling the method above would notice it changing to BEFORE_COMMIT or to a
    // plain @EventListener, and either would put the message back inside the transaction the
    // rollback test in PasswordResetIT exists to keep it out of.
    Method listener =
        PasswordResetMailer.class.getDeclaredMethod("send", PasswordResetMailEvent.class);

    // when
    TransactionalEventListener annotation =
        listener.getAnnotation(TransactionalEventListener.class);

    // then
    assertThat(annotation).isNotNull();
    assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
    // and: fallbackExecution stays off. With no transaction there is no commit to wait for, and
    // "send it anyway" is exactly the behaviour this class was written to remove.
    assertThat(annotation.fallbackExecution()).isFalse();
  }

  @Test
  void should_carryNeitherTheLinkNorTheRecipient_when_theEventIsRendered() {
    // given / when: ApplicationListenerMethodAdapter.getInvocationErrorMessage appends each
    // resolved argument as [value=…], and that message ends up in a log one frame out. The path
    // is narrower than it first looks — a RuntimeException from the listener is rethrown bare
    // and never builds it — so this is cheap insurance rather than a live leak, exactly like the
    // properties records (constraint 17, Requirements 4.4). See the event's own javadoc.
    String rendered = new PasswordResetMailEvent(TO, SUBJECT, BODY).toString();

    // then
    assertThat(rendered).doesNotContain(BODY).doesNotContain(TO).contains(SUBJECT);
  }
}
