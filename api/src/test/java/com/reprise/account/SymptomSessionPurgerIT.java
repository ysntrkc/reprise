package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class SymptomSessionPurgerIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Autowired private TransactionTemplate transactions;
  @Autowired private List<AccountPurger> purgers;

  @Test
  void should_removeLiveAndTombstonedChildren_when_purgingOneUser() {
    // Given
    UUID owner = fixture.user().id();
    UUID other = fixture.user().id();
    UUID ownerSession = sessionTree(owner, false);
    sessionTree(owner, true);
    UUID otherSession = sessionTree(other, false);
    symptomTree(owner, ownerSession, false);
    symptomTree(owner, ownerSession, true);
    symptomTree(other, otherSession, false);
    assertCounts(owner, 2, 2, 2, 2, 4);
    assertCounts(other, 1, 1, 1, 1, 2);

    // When
    int deleted =
        transactions.execute(status -> purger(1).purgeUser(owner) + purger(2).purgeUser(owner));

    // Then
    assertThat(deleted).isEqualTo(12);
    assertCounts(owner, 0, 0, 0, 0, 0);
    assertCounts(other, 1, 1, 1, 1, 2);
    int retried =
        transactions.execute(status -> purger(1).purgeUser(owner) + purger(2).purgeUser(owner));
    assertThat(retried).isZero();
  }

  private AccountPurger purger(int order) {
    return purgers.stream().filter(purger -> purger.order() == order).findFirst().orElseThrow();
  }

  private UUID sessionTree(UUID userId, boolean deleted) {
    UUID sessionId = fixture.session(userId, LocalDate.of(2026, 9, 1)).id();
    UUID exerciseId = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO session_exercises (id, session_id, custom_name, order_index, kind, deleted_at)
        VALUES (?, ?, 'Test exercise', 1, 'STRENGTH', CASE WHEN ? THEN now() ELSE NULL END)
        """,
        exerciseId,
        sessionId,
        deleted);
    insertSet(exerciseId, false);
    insertSet(exerciseId, true);
    if (deleted) {
      jdbc.update("UPDATE workout_sessions SET deleted_at = now() WHERE id = ?", sessionId);
    }
    return sessionId;
  }

  private void insertSet(UUID exerciseId, boolean deleted) {
    jdbc.update(
        """
        INSERT INTO exercise_sets (id, session_exercise_id, set_index, deleted_at)
        VALUES (?, ?, ?, CASE WHEN ? THEN now() ELSE NULL END)
        """,
        UuidV7.generate(),
        exerciseId,
        deleted ? 2 : 1,
        deleted);
  }

  private void symptomTree(UUID userId, UUID sessionId, boolean deleted) {
    UUID issueId = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_issues (id, user_id, title_encrypted, opened_on, deleted_at)
        VALUES (?, ?, ?, '2026-09-01', CASE WHEN ? THEN now() ELSE NULL END)
        """,
        issueId,
        userId,
        new byte[] {1, 2, 3},
        deleted);
    jdbc.update(
        """
        INSERT INTO symptom_entries
            (id, user_id, occurred_on, body_region, severity, related_session_id, issue_id, deleted_at)
        VALUES (?, ?, '2026-09-01', 'BACK', 3, ?, ?, CASE WHEN ? THEN now() ELSE NULL END)
        """,
        UuidV7.generate(),
        userId,
        sessionId,
        issueId,
        deleted);
  }

  private void assertCounts(
      UUID userId, int issues, int entries, int sessions, int exercises, int sets) {
    assertThat(count("SELECT count(*) FROM symptom_issues WHERE user_id = ?", userId))
        .isEqualTo(issues);
    assertThat(count("SELECT count(*) FROM symptom_entries WHERE user_id = ?", userId))
        .isEqualTo(entries);
    assertThat(count("SELECT count(*) FROM workout_sessions WHERE user_id = ?", userId))
        .isEqualTo(sessions);
    assertThat(
            count(
                """
                SELECT count(*) FROM session_exercises se
                JOIN workout_sessions s ON s.id = se.session_id WHERE s.user_id = ?
                """,
                userId))
        .isEqualTo(exercises);
    assertThat(
            count(
                """
                SELECT count(*) FROM exercise_sets es
                JOIN session_exercises se ON se.id = es.session_exercise_id
                JOIN workout_sessions s ON s.id = se.session_id WHERE s.user_id = ?
                """,
                userId))
        .isEqualTo(sets);
  }

  private int count(String sql, UUID userId) {
    return jdbc.queryForObject(sql, Integer.class, userId);
  }
}
