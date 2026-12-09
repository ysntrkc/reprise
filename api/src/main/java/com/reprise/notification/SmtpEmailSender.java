package com.reprise.notification;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** Plain-text SMTP. In development this reaches mailpit on localhost:1025. */
@Component
@RequiredArgsConstructor
class SmtpEmailSender implements EmailSender {

  private final JavaMailSender mailSender;

  /**
   * Dispatched to another thread, which is a security property here and not a performance one:
   * {@code /auth/password/forgot} answers 204 whether or not the address has an account, and an
   * SMTP round trip on the request thread would let the response <em>time</em> answer the question
   * the body refuses to — hundreds of milliseconds for a known address against microseconds for an
   * unknown one, one request, no statistics required.
   *
   * <p>It also means a mail server that is down cannot turn a 204 into a 500 for known addresses
   * only, which would be the same oracle wearing a different hat. The failure surfaces as Spring's
   * uncaught-async log line, which names the method and not its arguments — so the reset link
   * inside {@code body} never reaches a log.
   */
  @Async
  @Override
  public void send(String to, String subject, String body) {
    SimpleMailMessage message = new SimpleMailMessage();
    message.setTo(to);
    message.setSubject(subject);
    message.setText(body);
    mailSender.send(message);
  }
}
