package com.reprise.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns {@code @Scheduled} from an annotation into behaviour, exactly as {@link AsyncConfig} does
 * for {@code @Async} and with the same trap behind it: without this the post-processor that reads
 * the annotation is never registered, every scheduled method simply never runs, and nothing
 * anywhere says so. A cleanup job that silently never fires looks identical to a cleanup job with
 * nothing to clean, which is why {@code ScheduledJobsIT} asserts the registration rather than
 * trusting it.
 *
 * <p>The foundation's design named this class and the folder-structure document lists it, but it
 * was never written — {@code AuthTokenCleanupJob} is the first scheduled work in the project and
 * brought it with it.
 *
 * <p>No {@code TaskScheduler} is declared. Boot supplies one, and because {@code
 * spring.threads.virtual.enabled} is set it is a {@code SimpleAsyncTaskScheduler} — a virtual
 * thread per execution — rather than the single-threaded {@code ThreadPoolTaskScheduler} Boot
 * defaults to otherwise. Checked against a running context rather than assumed, because the
 * difference matters to what may overlap: nothing bounds concurrency between two different jobs.
 * What is guaranteed is that a cron task never overlaps <em>itself</em>, and not by the scheduler —
 * {@code ReschedulingRunnable} computes the next execution only after the previous one returns.
 * That is what {@code AuthTokenCleanupJob} relies on; it needs no lock of its own.
 */
@Configuration
@EnableScheduling
class SchedulingConfig {}
