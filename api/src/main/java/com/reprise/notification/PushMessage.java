package com.reprise.notification;

/**
 * What a notification shows and where a tap goes; the service worker reads this JSON. Nothing about
 * the user's training goes in it, because it sits on a lock screen.
 */
record PushMessage(String title, String body, String url) {

  private static final String TITLE = "Time to train";
  private static final String DEFAULT_BODY = "Open Reprise to start your next session";
  private static final String URL = "/routines";

  /** A reminder's own message when it has one, else the default line. */
  static PushMessage reminder(String message) {
    return new PushMessage(
        TITLE, message == null || message.isBlank() ? DEFAULT_BODY : message, URL);
  }

  static PushMessage test() {
    return new PushMessage(TITLE, "This is how Reprise reminders look", URL);
  }
}
