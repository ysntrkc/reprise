package com.reprise.fixture;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

/**
 * Everything the application logged while a body ran, so a test can assert what is <em>not</em> in
 * it.
 *
 * <p>Requirements 4.4 says an email address is never logged <b>at any level</b>, and that is a
 * claim about text nobody can make by reading the one line they wrote: a submitted value reaches a
 * log through somebody else's formatter far more easily than through one's own. PostgreSQL puts the
 * conflicting key in the {@code Detail:} line of a unique violation, pgjdbc carries that into the
 * exception message, and Hibernate's {@code SqlExceptionHelper} prints that message at ERROR before
 * any application code has seen the exception. So this captures the <em>root</em> logger, and
 * {@link #lines()} renders each event's message together with its whole cause chain — the two
 * places a value hides.
 *
 * <p>Named loggers can be raised to DEBUG for the duration. Only the ones that could plausibly
 * carry a payload are worth raising; raising the root would bury the run in Spring's own tracing
 * for no extra coverage.
 */
public final class CapturedLog implements AutoCloseable {

  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
  private final Map<Logger, Level> restore = new LinkedHashMap<>();

  private CapturedLog(String... raiseToDebug) {
    appender.start();
    root.addAppender(appender);
    for (String name : raiseToDebug) {
      Logger logger = (Logger) LoggerFactory.getLogger(name);
      restore.put(logger, logger.getLevel());
      logger.setLevel(Level.DEBUG);
    }
  }

  /** Starts capturing, and raises the named loggers to DEBUG until this is closed. */
  public static CapturedLog raisingToDebug(String... loggerNames) {
    return new CapturedLog(loggerNames);
  }

  /**
   * Holds the named loggers at INFO for the duration, so a broad {@link #raisingToDebug} does not
   * reach them through inheritance.
   *
   * <p>There is one caller and one reason for it, and it is worth stating rather than leaving as a
   * general facility: {@code org.hibernate.orm.event} at DEBUG dumps every flushed entity's whole
   * state, which is what that logger is <em>for</em>. Raising it is asking Hibernate to print the
   * values, so a capture that raised it and then asserted no value appeared would be asserting
   * against its own instruction rather than against a leak.
   */
  public CapturedLog silencing(String... loggerNames) {
    for (String name : loggerNames) {
      Logger logger = (Logger) LoggerFactory.getLogger(name);
      restore.putIfAbsent(logger, logger.getLevel());
      logger.setLevel(Level.INFO);
    }
    return this;
  }

  /** One string per event: its rendered message followed by every message in its cause chain. */
  public List<String> lines() {
    List<String> rendered = new ArrayList<>();
    for (ILoggingEvent event : appender.list) {
      StringBuilder line = new StringBuilder(event.getFormattedMessage());
      for (IThrowableProxy cause = event.getThrowableProxy();
          cause != null;
          cause = cause.getCause()) {
        line.append(" | ").append(cause.getClassName()).append(": ").append(cause.getMessage());
      }
      rendered.add(line.toString());
    }
    return rendered;
  }

  /** The events themselves, for assertions about level or about a throwable being attached. */
  public List<ILoggingEvent> events() {
    return List.copyOf(appender.list);
  }

  @Override
  public void close() {
    restore.forEach(Logger::setLevel);
    root.detachAppender(appender);
    appender.stop();
  }
}
