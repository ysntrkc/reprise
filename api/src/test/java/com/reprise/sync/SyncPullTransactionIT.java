package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.sync.dto.response.PullResponse;

/**
 * One pull, one transaction.
 *
 * <p>{@link PullAssembler#pull} fans out across every handler, and each aggregate handler resolves
 * the payload of every live row it returns through its service's {@code get} — itself
 * {@code @Transactional(readOnly = true)}. With no transaction of its own on {@code pull}, each of
 * those calls opened one: a twenty-row page was measured at twenty transactions, one per {@code
 * get}, each taking its own connection out of the pool and its own read view. A page assembled that
 * way is a sequence of readings rather than one, and it is the only list route in this codebase
 * built from more than one query.
 *
 * <p><b>What this does not claim.</b> One transaction is not one snapshot: PostgreSQL runs READ
 * COMMITTED and Spring asks for no other isolation here, so each statement inside the transaction
 * still takes its own snapshot and a row committed by another device mid-page is still seen by the
 * statements that follow it. {@code SyncLagIT}'s own javadoc says the same thing from the other
 * side. What collapsing them buys is one connection instead of twenty, one boundary to reason
 * about, and the read view {@code SyncService.status} already documents wanting for the same
 * reason.
 *
 * <p><b>Deliberately not {@code @Transactional}</b>: a test-owned transaction is exactly what
 * {@code pull} would join, so the count would read 1 whether or not the annotation exists and this
 * class would prove nothing.
 */
class SyncPullTransactionIT extends AbstractIntegrationTest {

  private static final int ROWS = 20;

  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManagerFactory entityManagerFactory;

  private Statistics statistics;
  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndCountFromZero() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userId = insertUser();
    statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.setStatisticsEnabled(true);
    statistics.clear();
  }

  @AfterEach
  void emptyTheSystem() {
    // Off again: the SessionFactory is a singleton in a context the whole suite shares, and
    // statistics left enabled would be collected for every class that runs after this one.
    statistics.setStatisticsEnabled(false);
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_runInOneTransaction_when_aPageIsAssembledFromManyRows() {
    // given: twenty live routines, each of which the routine handler resolves through
    // RoutineService.get while turning the keyset row into a SyncRecord
    for (int index = 0; index < ROWS; index++) {
      insertRoutine("Routine " + index);
    }
    statistics.clear();

    // when
    PullResponse pull =
        pullAssembler.pull(userId, null, 50, false, EnumSet.allOf(SyncEntityType.class));

    // then: the page really is the twenty rows, so the count below is not the count of an
    // accidentally empty walk
    assertThat(pull.changes()).hasSize(ROWS);
    assertThat(statistics.getTransactionCount()).isOne();
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("sync-pull-transaction"),
        "$2a$12$notarealhash",
        "Sync Pull Probe");
    return id;
  }

  private void insertRoutine(String name) {
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version, updated_at) VALUES (?, ?, ?, 0, ?)",
        UuidV7.generate(),
        userId,
        name,
        Timestamp.from(Instant.parse("2026-08-20T10:00:00Z")));
  }
}
