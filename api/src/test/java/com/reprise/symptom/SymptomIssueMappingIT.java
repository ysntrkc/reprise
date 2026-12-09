package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class SymptomIssueMappingIT extends AbstractIntegrationTest {

  private static final UUID ZERO_ID = new UUID(0L, 0L);
  private static final Instant FEED_TIME = Instant.parse("2026-09-20T12:00:00Z");

  @Autowired private SymptomIssueRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_writeDatesByNameAndCiphertextToTheRawColumn_when_anIssueIsSaved() {
    // Given
    UUID userId = fixture.user().id();
    String title = "Left knee flare";
    SymptomIssue issue = issue(userId, title);
    issue.setBodyRegion(null);
    issue.setOpenedOn(LocalDate.of(2026, 9, 12));
    issue.setResolvedOn(LocalDate.of(2026, 9, 18));

    // When
    repository.saveAndFlush(issue);
    LocalDate openedOn =
        jdbc.queryForObject(
            "SELECT opened_on FROM symptom_issues WHERE id = ?",
            (rs, rowNum) -> rs.getObject("opened_on", LocalDate.class),
            issue.getId());
    LocalDate resolvedOn =
        jdbc.queryForObject(
            "SELECT resolved_on FROM symptom_issues WHERE id = ?",
            (rs, rowNum) -> rs.getObject("resolved_on", LocalDate.class),
            issue.getId());
    byte[] stored =
        jdbc.queryForObject(
            "SELECT title_encrypted FROM symptom_issues WHERE id = ?", byte[].class, issue.getId());
    String bodyRegion =
        jdbc.queryForObject(
            "SELECT body_region FROM symptom_issues WHERE id = ?", String.class, issue.getId());

    // Then: read date columns by name and inspect database bytes rather than the entity's title.
    assertThat(openedOn).isEqualTo(LocalDate.of(2026, 9, 12));
    assertThat(resolvedOn).isEqualTo(LocalDate.of(2026, 9, 18));
    assertThat(bodyRegion).isNull();
    byte[] plaintext = title.getBytes(StandardCharsets.UTF_8);
    assertThat(Arrays.equals(stored, plaintext)).isFalse();
    assertThat(HexFormat.of().formatHex(stored))
        .doesNotContain(HexFormat.of().formatHex(plaintext));
  }

  @Test
  void should_scopeBothFeedQueriesAndKeepTombstones_when_twoUsersHaveIssues() {
    // Given: two real PostgreSQL users, two of A's rows and one of B's.
    UUID userA = fixture.user().id();
    UUID userB = fixture.user().id();
    SymptomIssue live = repository.saveAndFlush(issue(userA, "A live"));
    SymptomIssue deleted = repository.saveAndFlush(issue(userA, "A deleted"));
    SymptomIssue foreign = repository.saveAndFlush(issue(userB, "B private"));
    deleted.setDeletedAt(FEED_TIME);
    repository.saveAndFlush(deleted);
    jdbc.update(
        "UPDATE symptom_issues SET updated_at = ? WHERE id IN (?, ?, ?)",
        Timestamp.from(FEED_TIME),
        live.getId(),
        deleted.getId(),
        foreign.getId());
    Instant foreignTime = FEED_TIME.plusSeconds(60);
    jdbc.update(
        "UPDATE symptom_issues SET updated_at = ? WHERE id = ?",
        Timestamp.from(foreignTime),
        foreign.getId());
    entityManager.clear();

    // When
    List<UUID> ids =
        repository.findChangedIdsForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(10));
    List<UUID> loaded =
        repository
            .findAllByUserIdAndIdIn(userA, List.of(live.getId(), deleted.getId(), foreign.getId()))
            .stream()
            .map(SymptomIssue::getId)
            .toList();

    // Then: both queries exclude B; neither filters A's tombstone.
    assertThat(ids).containsExactlyInAnyOrder(live.getId(), deleted.getId());
    assertThat(loaded).containsExactlyInAnyOrder(live.getId(), deleted.getId());
    assertThat(repository.findByIdAndUserId(foreign.getId(), userA)).isEmpty();
    assertThat(repository.findByIdAndUserId(deleted.getId(), userA)).isPresent();

    assertThat(repository.ownerMatches(userA, deleted.getId())).contains(true);
    assertThat(repository.ownerMatches(userA, foreign.getId())).contains(false);
    assertThat(repository.ownerMatches(userA, UuidV7.generate())).isEmpty();
    assertThat(repository.existsByIdAndUserId(deleted.getId(), userA)).isTrue();
    assertThat(repository.existsByIdAndUserId(foreign.getId(), userA)).isFalse();
    assertThat(repository.findOldestTombstone(userA)).contains(FEED_TIME);
    assertThat(repository.findOldestTombstone(userB)).isEmpty();
    assertThat(repository.findLatestChange(userA)).contains(FEED_TIME);
    assertThat(repository.findLatestChange(userB)).contains(foreignTime);

    List<UUID> first =
        repository.findChangedIdsForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(1));
    List<UUID> second =
        repository.findChangedIdsForUser(userA, FEED_TIME, first.getFirst(), Limit.of(1));
    assertThat(second).containsExactly(ids.get(1));
  }

  @Test
  void should_selectOnlyIds_when_anIssueTitleCannotBeDecrypted() {
    // Given
    UUID userId = fixture.user().id();
    SymptomIssue issue = repository.saveAndFlush(issue(userId, "Readable before corruption"));
    jdbc.update(
        "UPDATE symptom_issues SET title_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        issue.getId());
    entityManager.clear();

    // When/Then: a pull can identify the page without converting its text.
    assertThat(repository.findChangedIdsForUser(userId, Instant.EPOCH, ZERO_ID, Limit.of(10)))
        .contains(issue.getId());
  }

  @Test
  void should_rejectAResolutionBeforeOpening_when_theDatabaseCheckRuns() {
    // Given
    UUID userId = fixture.user().id();
    UUID id = UuidV7.generate();

    // When/Then
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO symptom_issues "
                        + "(id, user_id, title_encrypted, opened_on, resolved_on) "
                        + "VALUES (?, ?, ?, ?, ?)",
                    id,
                    userId,
                    new byte[] {0x01},
                    LocalDate.of(2026, 9, 18),
                    LocalDate.of(2026, 9, 12)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static SymptomIssue issue(UUID userId, String title) {
    SymptomIssue issue = new SymptomIssue();
    issue.setId(UuidV7.generate());
    issue.setUserId(userId);
    issue.setTitle(title);
    issue.setOpenedOn(LocalDate.of(2026, 9, 12));
    return issue;
  }
}
