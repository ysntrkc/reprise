package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.TestDataFixture;

class RoutineShareMappingIT extends AbstractIntegrationTest {

  @Autowired private RoutineShareRepository shares;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Share Probe");
    return id;
  }

  @Test
  void should_mapEveryColumnByName_when_aLinkAcceptanceIsStored() {
    // Given: a sharer, an acceptor, a routine and a reusable link row
    TestDataFixture fixture = new TestDataFixture(jdbc);
    UUID sharer = insertUser("a@example.com");
    UUID acceptor = insertUser("b@example.com");
    UUID routine = fixture.routine(sharer, "Push");

    RoutineShare link = new RoutineShare();
    link.setId(UuidV7.generate());
    link.setRoutineId(routine);
    link.setSharedByUserId(sharer);
    link.setShareToken("a".repeat(64));
    link.setStatus(RoutineShareStatus.PENDING);
    link.setReusable(true);
    link.setExpiresAt(Instant.parse("2026-11-01T00:00:00Z"));
    shares.saveAndFlush(link);

    RoutineShare acceptance = new RoutineShare();
    acceptance.setId(UuidV7.generate());
    acceptance.setRoutineId(routine);
    acceptance.setSharedByUserId(sharer);
    acceptance.setSharedWithUserId(acceptor);
    acceptance.setStatus(RoutineShareStatus.ACCEPTED);
    acceptance.setLinkShareId(link.getId());
    acceptance.setRespondedAt(Instant.parse("2026-10-20T00:00:00Z"));

    // When
    shares.saveAndFlush(acceptance);

    // Then
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM routine_shares WHERE id = ?", acceptance.getId());
    assertThat(row.get("shared_with_user_id")).isEqualTo(acceptor);
    assertThat(row.get("shared_by_user_id")).isEqualTo(sharer);
    assertThat(row.get("link_share_id")).isEqualTo(link.getId());
    assertThat(row.get("reusable")).isEqualTo(false);
    assertThat(
            jdbc.queryForObject(
                "SELECT share_token FROM routine_shares WHERE id = ?", String.class, link.getId()))
        .hasSize(64);
  }
}
