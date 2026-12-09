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
class SymptomEntryMappingIT extends AbstractIntegrationTest {

  private static final UUID ZERO_ID = new UUID(0L, 0L);
  private static final Instant FEED_TIME = Instant.parse("2026-09-20T12:00:00Z");
  private static final Instant FOREIGN_LATEST = FEED_TIME.plusSeconds(60);
  private static final Instant FOREIGN_OLDEST_TOMBSTONE = FEED_TIME.minusSeconds(60);

  @Autowired private SymptomEntryRepository repository;
  @Autowired private SymptomIssueRepository issueRepository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_writeThreeDistinctReferencesByNameAndEncryptBothTexts_when_saved() {
    // Given: each UUID exists in all three target tables. A swapped @Column mapping therefore
    // passes every FK and must be caught by the named-column assertions.
    UUID userId = fixture.user().id();
    UUID sessionId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    UUID issueId = UuidV7.generate();
    seedEveryReferenceType(userId, sessionId, exerciseId, issueId);
    String description = "Pain after the third set";
    String customName = "Rehab knee raise";
    SymptomEntry entry = entry(userId);
    entry.setRelatedSessionId(sessionId);
    entry.setRelatedExerciseId(exerciseId);
    entry.setIssueId(issueId);
    entry.setDescription(description);
    // The V19 identity CHECK forbids a name together with an exercise id. Check that encrypted
    // name on a separate entry, while the first entry guards all three UUID column mappings.
    SymptomEntry named = entry(userId);
    named.setCustomExerciseName(customName);

    // When
    repository.saveAndFlush(entry);
    repository.saveAndFlush(named);
    UUID storedSessionId =
        jdbc.queryForObject(
            "SELECT related_session_id FROM symptom_entries WHERE id = ?",
            UUID.class,
            entry.getId());
    UUID storedExerciseId =
        jdbc.queryForObject(
            "SELECT related_exercise_id FROM symptom_entries WHERE id = ?",
            UUID.class,
            entry.getId());
    UUID storedIssueId =
        jdbc.queryForObject(
            "SELECT issue_id FROM symptom_entries WHERE id = ?", UUID.class, entry.getId());
    LocalDate occurredOn =
        jdbc.queryForObject(
            "SELECT occurred_on FROM symptom_entries WHERE id = ?",
            (rs, rowNum) -> rs.getObject("occurred_on", LocalDate.class),
            entry.getId());
    byte[] descriptionBytes =
        jdbc.queryForObject(
            "SELECT description_encrypted FROM symptom_entries WHERE id = ?",
            byte[].class,
            entry.getId());
    byte[] nameBytes =
        jdbc.queryForObject(
            "SELECT custom_exercise_name_encrypted FROM symptom_entries WHERE id = ?",
            byte[].class,
            named.getId());

    // Then
    assertThat(storedSessionId).isEqualTo(sessionId);
    assertThat(storedExerciseId).isEqualTo(exerciseId);
    assertThat(storedIssueId).isEqualTo(issueId);
    assertThat(occurredOn).isEqualTo(LocalDate.of(2026, 9, 20));
    assertEncrypted(descriptionBytes, description);
    assertEncrypted(nameBytes, customName);
  }

  @Test
  void should_scopeBothFeedQueriesAndKeepTombstones_when_twoUsersHaveEntries() {
    // Given: B's later change and older tombstone change every scoped aggregate if a user
    // predicate is removed.
    UUID userA = fixture.user().id();
    UUID userB = fixture.user().id();
    SymptomEntry live = repository.saveAndFlush(entry(userA));
    SymptomEntry deleted = repository.saveAndFlush(entry(userA));
    SymptomEntry foreign = repository.saveAndFlush(entry(userB));
    deleted.setDeletedAt(FEED_TIME);
    foreign.setDeletedAt(FOREIGN_OLDEST_TOMBSTONE);
    repository.saveAndFlush(deleted);
    repository.saveAndFlush(foreign);
    jdbc.update(
        "UPDATE symptom_entries SET updated_at = ? WHERE id IN (?, ?)",
        Timestamp.from(FEED_TIME),
        live.getId(),
        deleted.getId());
    jdbc.update(
        "UPDATE symptom_entries SET updated_at = ? WHERE id = ?",
        Timestamp.from(FOREIGN_LATEST),
        foreign.getId());
    entityManager.clear();

    // When
    List<UUID> ids =
        repository.findChangedIdsForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(10));
    List<UUID> loaded =
        repository
            .findAllByUserIdAndIdIn(userA, List.of(live.getId(), deleted.getId(), foreign.getId()))
            .stream()
            .map(SymptomEntry::getId)
            .toList();

    // Then: both queries exclude B; neither filters A's tombstone.
    assertThat(ids).containsExactlyInAnyOrder(live.getId(), deleted.getId());
    assertThat(loaded).containsExactlyInAnyOrder(live.getId(), deleted.getId());
    assertThat(repository.findByIdAndUserId(foreign.getId(), userA)).isEmpty();
    assertThat(repository.findByIdAndUserId(deleted.getId(), userA)).isPresent();

    assertThat(repository.ownerMatches(userA, deleted.getId())).contains(true);
    assertThat(repository.ownerMatches(userA, foreign.getId())).contains(false);
    assertThat(repository.ownerMatches(userA, UuidV7.generate())).isEmpty();
    assertThat(repository.findOldestTombstone(userA)).contains(FEED_TIME);
    assertThat(repository.findOldestTombstone(userB)).contains(FOREIGN_OLDEST_TOMBSTONE);
    assertThat(repository.findLatestChange(userA)).contains(FEED_TIME);
    assertThat(repository.findLatestChange(userB)).contains(FOREIGN_LATEST);

    List<UUID> first =
        repository.findChangedIdsForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(1));
    List<UUID> second =
        repository.findChangedIdsForUser(userA, FEED_TIME, first.getFirst(), Limit.of(1));
    assertThat(second).containsExactly(ids.get(1));
  }

  @Test
  void should_selectOnlyIds_when_anEntryDescriptionCannotBeDecrypted() {
    // Given
    UUID userId = fixture.user().id();
    SymptomEntry entry = repository.saveAndFlush(entry(userId));
    jdbc.update(
        "UPDATE symptom_entries SET description_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        entry.getId());
    entityManager.clear();

    // When/Then: a pull can identify the page without converting its text.
    assertThat(repository.findChangedIdsForUser(userId, Instant.EPOCH, ZERO_ID, Limit.of(10)))
        .contains(entry.getId());
  }

  @Test
  void should_rejectExerciseIdTogetherWithEncryptedCustomName_when_checkRuns() {
    // Given
    UUID userId = fixture.user().id();
    UUID exerciseId = fixture.exercise("Knee extension probe");

    // When/Then
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO symptom_entries "
                        + "(id, user_id, occurred_on, body_region, severity, "
                        + "related_exercise_id, custom_exercise_name_encrypted) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    UuidV7.generate(),
                    userId,
                    LocalDate.of(2026, 9, 20),
                    "KNEE_LEFT",
                    (short) 4,
                    exerciseId,
                    new byte[] {0x01}))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private void seedEveryReferenceType(UUID userId, UUID... ids) {
    for (UUID id : ids) {
      jdbc.update(
          "INSERT INTO workout_sessions (id, user_id, performed_on) VALUES (?, ?, ?)",
          id,
          userId,
          LocalDate.of(2026, 9, 20));
      jdbc.update(
          "INSERT INTO exercises (id, name, name_normalized, source) " + "VALUES (?, ?, ?, 'USER')",
          id,
          "Probe " + id,
          ("Probe " + id).toLowerCase());
      SymptomIssue issue = new SymptomIssue();
      issue.setId(id);
      issue.setUserId(userId);
      issue.setTitle("Issue " + id);
      issue.setOpenedOn(LocalDate.of(2026, 9, 19));
      issueRepository.saveAndFlush(issue);
    }
  }

  private static SymptomEntry entry(UUID userId) {
    SymptomEntry entry = new SymptomEntry();
    entry.setId(UuidV7.generate());
    entry.setUserId(userId);
    entry.setOccurredOn(LocalDate.of(2026, 9, 20));
    entry.setBodyRegion("KNEE_LEFT");
    entry.setSeverity((short) 4);
    return entry;
  }

  private static void assertEncrypted(byte[] stored, String text) {
    byte[] plaintext = text.getBytes(StandardCharsets.UTF_8);
    assertThat(Arrays.equals(stored, plaintext)).isFalse();
    assertThat(HexFormat.of().formatHex(stored))
        .doesNotContain(HexFormat.of().formatHex(plaintext));
  }
}
