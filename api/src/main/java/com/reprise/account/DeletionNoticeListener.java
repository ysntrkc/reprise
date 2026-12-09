package com.reprise.account;

import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.reprise.notification.EmailSender;

import lombok.RequiredArgsConstructor;

/**
 * Dispatches account deletion notification emails only after the requesting transaction commits.
 */
@Component
@RequiredArgsConstructor
class DeletionNoticeListener {

  private final EmailSender emailSender;

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  void onDeletionNotice(DeletionNotice event) {
    if (event.cancelled()) {
      emailSender.send(
          event.email(),
          "Reprise account deletion cancelled",
          "Your Reprise account deletion has been cancelled.");
    } else {
      LocalDate date = LocalDate.ofInstant(event.scheduledFor(), ZoneOffset.UTC);
      emailSender.send(
          event.email(),
          "Reprise account deletion scheduled",
          "Your Reprise account will be deleted on "
              + date
              + ". If this wasn't you, sign in and cancel.");
    }
  }
}
