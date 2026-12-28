package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class MeasurementMappingIT extends AbstractIntegrationTest {

  private static final UUID ZERO_ID = new UUID(0L, 0L);
  private static final Instant FEED_TIME = Instant.parse("2026-09-20T12:00:00Z");
  private static final Instant FOREIGN_LATEST = FEED_TIME.plusSeconds(60);
  private static final Instant FOREIGN_OLDEST_TOMBSTONE = FEED_TIME.minusSeconds(60);

  @Autowired private BodyMeasurementRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_writeEveryNumericValueToItsNamedColumn_when_aMeasurementIsSaved() {
    // Given: every numeric column receives a distinct value. Six columns share numeric(5,1), so
    // repeated values would let two @Column names be swapped without this test noticing.
    UUID userId = fixture.user().id();
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(UuidV7.generate());
    measurement.setUserId(userId);
    measurement.setMeasuredOn(LocalDate.of(2026, 9, 20));
    measurement.setWeightKg(new BigDecimal("123.45"));
    measurement.setBodyFatPercent(new BigDecimal("67.8"));
    measurement.setWaistCm(new BigDecimal("101.1"));
    measurement.setChestCm(new BigDecimal("102.2"));
    measurement.setHipCm(new BigDecimal("103.3"));
    measurement.setArmCm(new BigDecimal("104.4"));
    measurement.setThighCm(new BigDecimal("105.5"));
    measurement.setNeckCm(new BigDecimal("106.6"));
    measurement.setNote("mapping guard");

    // When
    repository.saveAndFlush(measurement);

    // Then: read BY NAME through JDBC. An entity round trip is insufficient because a swapped
    // setter/getter pair would write and read the same wrong column.
    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT weight_kg, body_fat_percent, waist_cm, chest_cm,
                   hip_cm, arm_cm, thigh_cm, neck_cm
            FROM body_measurements
            WHERE id = ?
            """,
            measurement.getId());

    assertThat(row.get("weight_kg")).isEqualTo(new BigDecimal("123.45"));
    assertThat(row.get("body_fat_percent")).isEqualTo(new BigDecimal("67.8"));
    assertThat(row.get("waist_cm")).isEqualTo(new BigDecimal("101.1"));
    assertThat(row.get("chest_cm")).isEqualTo(new BigDecimal("102.2"));
    assertThat(row.get("hip_cm")).isEqualTo(new BigDecimal("103.3"));
    assertThat(row.get("arm_cm")).isEqualTo(new BigDecimal("104.4"));
    assertThat(row.get("thigh_cm")).isEqualTo(new BigDecimal("105.5"));
    assertThat(row.get("neck_cm")).isEqualTo(new BigDecimal("106.6"));
  }

  @Test
  void should_writeEachStampValueToItsNamedColumn_when_aStampIsRecordedAndCleared() {
    // Given: three stamp columns, written by two different statements, read back by name.
    Instant stamp = Instant.parse("2026-09-20T08:30:00Z");
    UUID mutationId = UuidV7.generate();
    BodyMeasurement measurement = measurement(fixture.user().id(), LocalDate.of(2026, 9, 20));
    measurement.setClientUpdatedAt(stamp);

    // When
    BodyMeasurement saved = repository.saveAndFlush(measurement);
    repository.recordClientStamp(saved, null, mutationId);
    Map<String, Object> stamped = stampColumns(saved.getId());
    repository.clearClientStamp(saved.getId());
    Map<String, Object> cleared = stampColumns(saved.getId());

    // Then
    assertThat(((Timestamp) stamped.get("client_updated_at")).toInstant()).isEqualTo(stamp);
    assertThat(stamped.get("client_stamp_version")).isEqualTo(saved.getVersion());
    assertThat(stamped.get("client_mutation_id")).isEqualTo(mutationId);
    assertThat(cleared.get("client_stamp_version")).isNull();
    assertThat(cleared.get("client_mutation_id")).isNull();
  }

  @Test
  void should_scopeEveryFeedQueryAndKeepTombstones_when_twoUsersHaveMeasurements() {
    // Given: B's later change and older tombstone change every scoped aggregate if a user
    // predicate is removed.
    UUID userA = fixture.user().id();
    UUID userB = fixture.user().id();
    BodyMeasurement live = repository.saveAndFlush(measurement(userA, LocalDate.of(2026, 9, 1)));
    BodyMeasurement deleted = measurement(userA, LocalDate.of(2026, 9, 2));
    BodyMeasurement foreign = measurement(userB, LocalDate.of(2026, 9, 1));
    deleted.setDeletedAt(FEED_TIME);
    foreign.setDeletedAt(FOREIGN_OLDEST_TOMBSTONE);
    repository.saveAndFlush(deleted);
    repository.saveAndFlush(foreign);
    jdbc.update(
        "UPDATE body_measurements SET updated_at = ? WHERE id IN (?, ?)",
        Timestamp.from(FEED_TIME),
        live.getId(),
        deleted.getId());
    jdbc.update(
        "UPDATE body_measurements SET updated_at = ? WHERE id = ?",
        Timestamp.from(FOREIGN_LATEST),
        foreign.getId());
    entityManager.clear();

    // When
    List<UUID> changed =
        repository
            .findChangedForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(10))
            .stream()
            .map(BodyMeasurement::getId)
            .toList();

    // Then: B never appears; A's tombstone does.
    assertThat(changed).containsExactlyInAnyOrder(live.getId(), deleted.getId());
    assertThat(repository.findOldestTombstone(userA)).contains(FEED_TIME);
    assertThat(repository.findOldestTombstone(userB)).contains(FOREIGN_OLDEST_TOMBSTONE);
    assertThat(repository.findLatestChange(userA)).contains(FEED_TIME);
    assertThat(repository.findLatestChange(userB)).contains(FOREIGN_LATEST);
    assertThat(repository.findLiveOnDate(userA, LocalDate.of(2026, 9, 1)))
        .map(BodyMeasurement::getId)
        .contains(live.getId());
    assertThat(repository.findLiveOnDate(userA, LocalDate.of(2026, 9, 2))).isEmpty();
    assertThat(repository.findLiveOnDate(userB, LocalDate.of(2026, 9, 1))).isEmpty();
    List<BodyMeasurement> first =
        repository.findChangedForUser(userA, FEED_TIME.minusSeconds(1), ZERO_ID, Limit.of(1));
    List<BodyMeasurement> second =
        repository.findChangedForUser(userA, FEED_TIME, first.getFirst().getId(), Limit.of(1));
    assertThat(second).extracting(BodyMeasurement::getId).containsExactly(changed.get(1));
  }

  private Map<String, Object> stampColumns(UUID id) {
    return jdbc.queryForMap(
        "SELECT client_updated_at, client_stamp_version, client_mutation_id "
            + "FROM body_measurements WHERE id = ?",
        id);
  }

  private static BodyMeasurement measurement(UUID userId, LocalDate measuredOn) {
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(UuidV7.generate());
    measurement.setUserId(userId);
    measurement.setMeasuredOn(measuredOn);
    measurement.setWeightKg(new BigDecimal("80.00"));
    return measurement;
  }
}
