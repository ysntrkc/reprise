package com.reprise.notification;

/**
 * Outbound mail, as the domain sees it. Services depend on this and never on JavaMailSender, so a
 * test asserts what would have been sent without opening a socket.
 *
 * <p>Handing a message over is not delivering it: the SMTP adapter returns before the server has
 * accepted anything and reports a failure to the log rather than to the caller. Nothing may make a
 * decision conditional on a send having worked.
 */
public interface EmailSender {

  void send(String to, String subject, String body);
}
