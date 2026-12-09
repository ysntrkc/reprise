package com.reprise.exception;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The two facts {@link GlobalExceptionHandler#handleDataIntegrityViolation} may read from a refused
 * write — what kind of rule broke, and which one — without reading the message, which is where
 * PostgreSQL and pgjdbc put the submitted values. Kept apart from the advice only because that file
 * is at Checkstyle's length limit; the handler itself stays there, so which advice answers a
 * refused write, and in what order against the catch-all, is unchanged.
 */
final class IntegrityViolations {

  /** PostgreSQL's SQLState for {@code unique_violation}. */
  private static final String UNIQUE_VIOLATION = "23505";

  private IntegrityViolations() {}

  /**
   * SQLState {@code 23505} from the driver, not a constraint-name match: a name says nothing about
   * the kind of rule it is. Read wherever it sits in the cause chain — Hibernate wraps the driver's
   * exception once, a {@code JdbcTemplate} write would not wrap it at all — and a refusal with no
   * readable state is not guessed to be a conflict.
   */
  static boolean isUnique(DataIntegrityViolationException e) {
    for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  /**
   * The violated constraint's name, which is schema vocabulary rather than anything a caller sent.
   * Hibernate is the only layer that separates it from the message; below it there is only the text
   * this method exists to avoid printing. Not to be confused with {@code
   * jakarta.validation.ConstraintViolationException}, which the advice imports: that one is Bean
   * Validation on the way in, this one the database on the way out.
   */
  static String constraintName(DataIntegrityViolationException e) {
    if (e.getCause() instanceof ConstraintViolationException violation
        && violation.getConstraintName() != null) {
      return violation.getConstraintName();
    }
    return "<unnamed>";
  }
}
