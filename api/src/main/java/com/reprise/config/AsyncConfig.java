package com.reprise.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Turns {@code @Async} from an annotation into behaviour. Without this the proxying post-processor
 * is never registered and every {@code @Async} method runs on the caller's thread, silently — the
 * same shape of trap as a {@code @Transactional} method that is not public. {@code
 * SmtpEmailSenderIT} is the standing guard: it fails if a send ever blocks its caller again.
 *
 * <p>No executor is declared. Boot's {@code applicationTaskExecutor} is the one this picks up, and
 * {@code spring.threads.virtual.enabled} makes it virtual-threaded, which is what a task that
 * spends its life waiting on a socket wants.
 */
@Configuration
@EnableAsync
class AsyncConfig {}
