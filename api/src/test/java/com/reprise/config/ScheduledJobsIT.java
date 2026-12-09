package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.support.SimpleTriggerContext;

import com.reprise.AbstractIntegrationTest;

/**
 * That the scheduled work is <em>registered</em>, which is the one thing about a scheduled job that
 * cannot be established by testing the job. Nothing about a missing {@code @EnableScheduling} is
 * loud: the annotation stays on the method, the bean is created, the context starts clean, and the
 * job never runs — indistinguishable, in every log this deployment keeps, from a job that runs
 * daily and finds nothing. The same shape of silence {@code AsyncConfig} guards against, and {@code
 * SchedulingConfig} was in fact absent from this project until the first job needed it.
 *
 * <p>Deliberately not a test of the scheduler's timekeeping: nothing here sleeps or waits. The
 * trigger is asked what it would do next from a fixed instant, which is arithmetic, and the work
 * itself is driven directly by {@code AuthTokenCleanupJobTest}.
 *
 * <p>Tasks are identified by {@code toString()} rather than by the method behind them, because
 * there is no supported way to reach that method: {@code Task.getRunnable()} hands back Spring's
 * own {@code OutcomeTrackingRunnable} wrapper, whose delegate is private. The wrapper forwards
 * {@code toString()} to the {@code ScheduledMethodRunnable} it holds, which renders as the
 * qualified method name — so the string below is Spring's rendering of a {@code Method}, not a
 * label anybody chose, and a renamed method changes it.
 */
class ScheduledJobsIT extends AbstractIntegrationTest {

  private static final String AUTH_TOKEN_SWEEP = "com.reprise.auth.AuthTokenCleanupJob.sweep";

  private static final String OAUTH_SWEEP = "com.reprise.oauth.OAuthCleanupJob.sweep";

  private static final String ACCOUNT_PURGE = "com.reprise.account.AccountPurgeJob.sweep";

  private static final String CATALOGUE_IMPORT =
      "com.reprise.exercise.catalog.CatalogImportJob.sweep";

  private static final String REMINDER_SWEEP = "com.reprise.notification.ReminderJob.sweep";

  /**
   * A Wednesday before the daily jobs have run: the auth sweep's answer must be 03:15 UTC, the
   * account purge's 03:30 UTC, and the catalogue import's the following Sunday, 2026-08-16, at
   * 04:00 UTC.
   */
  private static final Instant REFERENCE = Instant.parse("2026-08-12T00:00:00Z");

  @Autowired private ScheduledTaskHolder taskHolder;

  private List<String> registeredTasks() {
    return taskHolder.getScheduledTasks().stream()
        .map(ScheduledTask::getTask)
        .map(Task::toString)
        .toList();
  }

  private CronTask cronTask(String qualifiedMethod) {
    return taskHolder.getScheduledTasks().stream()
        .map(ScheduledTask::getTask)
        .filter(CronTask.class::isInstance)
        .map(CronTask.class::cast)
        .filter(task -> qualifiedMethod.equals(task.toString()))
        .findFirst()
        .orElseThrow(
            () ->
                new AssertionError(
                    "No cron task for %s; registered tasks were %s"
                        .formatted(qualifiedMethod, registeredTasks())));
  }

  @Test
  void should_registerTheAuthTokenSweep_when_theContextStarts() {
    // given / when: the whole point is that this resolves at all — without @EnableScheduling
    // there is no ScheduledTaskHolder to inject and no task to find
    CronTask task = cronTask(AUTH_TOKEN_SWEEP);

    // then
    assertThat(task.getExpression()).isEqualTo("0 15 3 * * *");
  }

  private Instant nextExecutionUnder(Trigger trigger, String ambientZone) {
    return trigger.nextExecution(
        new SimpleTriggerContext(Clock.fixed(REFERENCE, ZoneId.of(ambientZone))));
  }

  @Test
  void should_fireTheAuthTokenSweepAtQuarterPastThreeUtc_when_theAmbientZoneIsNotUtc() {
    // given
    Trigger trigger = cronTask(AUTH_TOKEN_SWEEP).getTrigger();

    // when: the same trigger asked from two ambient zones, neither of them UTC and neither of
    // them plausibly a CI host's default. The ambient zone is what an unpinned expression falls
    // back to, so asking from UTC — as this test first did — cannot tell a pinned expression
    // from an unpinned one, and the pin could be deleted with the suite still green.
    Instant fromNewYork = nextExecutionUnder(trigger, "America/New_York");
    Instant fromKathmandu = nextExecutionUnder(trigger, "Asia/Kathmandu");

    // then: 03:15 UTC from both, because the expression carries its own zone. Without the pin
    // these answer 07:15Z and 21:30Z respectively — the ambient zone's own 03:15 — and in
    // production that ambient clock is Clock.systemDefaultZone(), so the sweep would move to
    // 00:15 UTC on a container running Europe/Istanbul, which users.timezone defaults to.
    assertThat(fromNewYork).isEqualTo(Instant.parse("2026-08-12T03:15:00Z"));
    assertThat(fromKathmandu).isEqualTo(Instant.parse("2026-08-12T03:15:00Z"));
  }

  @Test
  void should_registerTheOAuthSweep_when_theContextStarts() {
    // given / when
    CronTask task = cronTask(OAUTH_SWEEP);

    // then: it shares the auth token sweep's schedule
    assertThat(task.getExpression()).isEqualTo("0 15 3 * * *");
  }

  @Test
  void should_fireTheOAuthSweepAtQuarterPastThreeUtc_when_theAmbientZoneIsNotUtc() {
    // given
    Trigger trigger = cronTask(OAUTH_SWEEP).getTrigger();

    // when
    Instant fromNewYork = nextExecutionUnder(trigger, "America/New_York");
    Instant fromKathmandu = nextExecutionUnder(trigger, "Asia/Kathmandu");

    // then
    assertThat(fromNewYork).isEqualTo(Instant.parse("2026-08-12T03:15:00Z"));
    assertThat(fromKathmandu).isEqualTo(Instant.parse("2026-08-12T03:15:00Z"));
  }

  @Test
  void should_registerTheAccountPurge_when_theContextStarts() {
    // Given / When
    CronTask task = cronTask(ACCOUNT_PURGE);

    // Then
    assertThat(task.getExpression()).isEqualTo("0 30 3 * * *");
  }

  @Test
  void should_fireTheAccountPurgeAtHalfPastThreeUtc_when_theAmbientZoneIsNotUtc() {
    // Given
    Trigger trigger = cronTask(ACCOUNT_PURGE).getTrigger();

    // When
    Instant fromNewYork = nextExecutionUnder(trigger, "America/New_York");
    Instant fromKathmandu = nextExecutionUnder(trigger, "Asia/Kathmandu");

    // Then
    assertThat(fromNewYork).isEqualTo(Instant.parse("2026-08-12T03:30:00Z"));
    assertThat(fromKathmandu).isEqualTo(Instant.parse("2026-08-12T03:30:00Z"));
  }

  @Test
  void should_registerTheReminderSweep_when_theContextStarts() {
    // given / when: registered even with no keys, so that adding them needs no code change; the
    // job itself returns at once while they are blank
    CronTask task = cronTask(REMINDER_SWEEP);

    // then
    assertThat(task.getExpression()).isEqualTo("0 * * * * *");
  }

  @Test
  void should_fireTheReminderSweepOnTheMinuteInUtc_when_theAmbientZoneIsNotUtc() {
    // given
    Trigger trigger = cronTask(REMINDER_SWEEP).getTrigger();

    // when: a minute boundary falls on the same instant in every zone, so this pins the schedule
    // (once a minute) rather than the zone; the zone attribute is the same one the other jobs use
    Instant fromNewYork = nextExecutionUnder(trigger, "America/New_York");
    Instant fromKathmandu = nextExecutionUnder(trigger, "Asia/Kathmandu");

    // then
    assertThat(fromNewYork).isEqualTo(Instant.parse("2026-08-12T00:01:00Z"));
    assertThat(fromKathmandu).isEqualTo(Instant.parse("2026-08-12T00:01:00Z"));
  }

  @Test
  void should_registerTheCatalogueImport_when_theContextStarts() {
    // given / when: the same silence covers catalogue refresh — an unregistered import looks
    // exactly like an import that found
    // nothing to change
    CronTask task = cronTask(CATALOGUE_IMPORT);

    // then: app.catalog.refresh-cron's default, resolved through the Environment
    assertThat(task.getExpression()).isEqualTo("0 0 4 * * SUN");
  }

  @Test
  void should_fireTheCatalogueImportAtFourUtcOnSunday_when_theAmbientZoneIsNotUtc() {
    // given
    Trigger trigger = cronTask(CATALOGUE_IMPORT).getTrigger();

    // when: two ambient zones, neither UTC — the same reason the auth sweep is asked twice. An
    // unpinned expression falls back to the trigger context's own clock, so asking from UTC
    // passes with the zone attribute deleted.
    Instant fromNewYork = nextExecutionUnder(trigger, "America/New_York");
    Instant fromKathmandu = nextExecutionUnder(trigger, "Asia/Kathmandu");

    // then: Sunday 2026-08-16 at 04:00 UTC from both. Without the pin they answer 08:00Z (New
    // York's own 04:00, UTC-4 in August) and Saturday 22:15Z (Kathmandu's, UTC+05:45) — a
    // catalogue refresh that lands on a different day of the week from the one configured.
    assertThat(fromNewYork).isEqualTo(Instant.parse("2026-08-16T04:00:00Z"));
    assertThat(fromKathmandu).isEqualTo(Instant.parse("2026-08-16T04:00:00Z"));
  }
}
