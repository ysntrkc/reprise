package com.reprise.fixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The fixture's own contract, for the one thing about it that fails misleadingly.
 *
 * <p>Five integration tests rest on {@link StagedWindow}, and its whole purpose is that a race test
 * which never raced fails <em>as itself</em>. A second {@link StagedWindow#meet} would have
 * defeated exactly that: it would have queued behind the first arrival on a two-thread pool, never
 * blocked on a lock, and been reported ten seconds later in the words this class uses to announce a
 * production regression. Nothing does it today, which is why it is worth a guard rather than a bug
 * report — the cost lands on whoever writes the sixth test, and lands as an hour spent debugging
 * the wrong system.
 */
class StagedWindowIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transactions;

  @Test
  void should_refuseAsItselfNamingTheFixture_when_aSecondArrivalIsStaged() {
    // given: a window held open over a row, with its one arrival already blocked behind it
    UUID id = insertUser();
    try (StagedWindow<Void> held =
        StagedWindow.open(
            transactions,
            jdbc,
            "the holder",
            () -> {
              jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, id);
              return null;
            })) {
      held.meet(
          "the first arrival",
          () -> jdbc.update("UPDATE users SET display_name = 'first' WHERE id = ?", id));

      // when / then: refused at once, naming the fixture rather than the system under test.
      // Without this it is the ten-second "never waited on the holder — the window was not
      // staged", which reads as the staging having silently degraded into a sequential test.
      assertThatThrownBy(
              () ->
                  held.meet(
                      "the second arrival",
                      () ->
                          jdbc.update("UPDATE users SET display_name = 'second' WHERE id = ?", id)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("StagedWindow stages one arrival")
          .hasMessageContaining("the second arrival");
    }
    // and: the fixture cleaned up after itself, so nothing here leaks into the next class
    assertThat(count(id)).isOne();
    jdbc.update("DELETE FROM users WHERE id = ?", id);
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        "staged-window@example.com",
        "$2a$12$notarealhash",
        "Probe");
    return id;
  }

  private long count(UUID id) {
    Long rows = jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Long.class, id);
    return rows == null ? 0 : rows;
  }
}
