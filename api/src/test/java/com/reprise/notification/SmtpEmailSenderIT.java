package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.reprise.AbstractIntegrationTest;

/**
 * The mail port as the application really wires it. {@code JavaMailSender} is mocked rather than
 * pointed at a server: what is under test is the adapter and the asynchrony around it, not
 * anybody's SMTP implementation.
 */
class SmtpEmailSenderIT extends AbstractIntegrationTest {

  private static final String TO = "ada@example.com";
  private static final String SUBJECT = "Reset your Reprise password";
  private static final String BODY = "Open this link to choose a new password.";

  @MockitoBean private JavaMailSender mailSender;
  @Autowired private EmailSender emailSender;

  @Test
  void should_carryTheAddressSubjectAndBody_when_aMessageIsSent() throws Exception {
    // given
    CountDownLatch sent = new CountDownLatch(1);
    willAnswer(call -> countDown(sent)).given(mailSender).send(any(SimpleMailMessage.class));

    // when
    emailSender.send(TO, SUBJECT, BODY);

    // then
    assertThat(sent.await(10, TimeUnit.SECONDS)).isTrue();
    ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(message.capture());
    assertThat(message.getValue().getTo()).containsExactly(TO);
    assertThat(message.getValue().getSubject()).isEqualTo(SUBJECT);
    assertThat(message.getValue().getText()).isEqualTo(BODY);
  }

  @Test
  void should_returnBeforeTheMailIsAccepted_when_theMailServerIsSlow() throws Exception {
    // given: a mail server that takes its time, which every real one does — a TCP connect, a
    // TLS handshake and a dialogue, none of it in the same order of magnitude as a query
    CountDownLatch sending = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    willAnswer(call -> hold(sending, release)).given(mailSender).send(any(SimpleMailMessage.class));

    try {
      // when / then: the caller does not wait for any of it. /auth/password/forgot answers 204
      // whether or not the address is known, and a send on the request thread would let the
      // response *time* answer the question the body refuses to — one request, one bit, no
      // statistics needed. The timeout is preemptive so a synchronous send fails the test
      // rather than hanging the suite.
      assertTimeoutPreemptively(Duration.ofSeconds(10), () -> emailSender.send(TO, SUBJECT, BODY));

      // and: it really was dispatched, rather than dropped on the floor
      assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
    } finally {
      release.countDown();
    }
  }

  private static Object countDown(CountDownLatch latch) {
    latch.countDown();
    return null;
  }

  private static Object hold(CountDownLatch entered, CountDownLatch release)
      throws InterruptedException {
    entered.countDown();
    release.await(10, TimeUnit.SECONDS);
    return null;
  }
}
