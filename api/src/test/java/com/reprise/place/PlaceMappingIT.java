package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.RackEntryFixture;

/**
 * Proves the {@code places} table and {@link Place} mapping round-trip through PostgreSQL, and that
 * {@code version} defaults to 0 rather than 1 for rows the application did not create — the exact
 * bug {@code V9__align_version_defaults_with_hibernate.sql} exists to fix on every other table.
 *
 * <p>{@code places} gained a by-name {@code jdbc} guard once V17 added {@code mode varchar(10)}
 * beside the existing {@code name varchar(60)}: two adjacent same-typed columns is exactly the
 * shape {@code RoutineMappingIT} and {@code SessionMappingIT} guard against, because {@code
 * ddl-auto: validate} only checks that each named column exists with a compatible type — a swapped
 * {@code @Column(name = …)} between {@code name} and {@code mode} would still validate, and the
 * entity's own setter/getter would share the mistake on an entity-only round trip. {@link
 * #should_writeModeAndEquipmentToTheirOwnColumns_when_aDescribedPlaceIsSaved()} reads both columns
 * by name in one query to catch that swap.
 */
class PlaceMappingIT extends AbstractIntegrationTest {

  @Autowired private PlaceRepository repository;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_startVersionAtZero_when_aRowIsInsertedOutsideTheApplication() {
    // given: the case the DEFAULT actually governs — a row the application did not create.
    // V9 exists because a DEFAULT of 1 puts such a row one version ahead of every
    // application-created row, and the client meets that as a 409 on its very first edit.
    UUID ownerId = insertUser(uniqueEmail("place-version"));
    UUID id = UuidV7.generate();

    // when
    jdbc.update(
        "INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, "Iron Vault");

    // then
    Integer version =
        jdbc.queryForObject("SELECT version FROM places WHERE id = ?", Integer.class, id);
    assertThat(version).isZero();
  }

  @Test
  void should_roundTripEveryColumn_when_savingAndReloading() {
    // given
    UUID ownerId = insertUser(uniqueEmail("place-roundtrip"));
    Place place = new Place();
    place.setId(UuidV7.generate());
    place.setOwnerId(ownerId);
    place.setName("Iron Vault");
    place.setArchived(false);

    // when
    repository.saveAndFlush(place);

    // then: read back by column name, not through the entity, so a swapped @Column(name = …)
    // cannot pass by writing and reading the same wrong column.
    String name =
        jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, place.getId());
    Boolean archived =
        jdbc.queryForObject(
            "SELECT is_archived FROM places WHERE id = ?", Boolean.class, place.getId());
    assertThat(name).isEqualTo("Iron Vault");
    assertThat(archived).isFalse();
  }

  @Test
  void should_writeModeAndEquipmentToTheirOwnColumns_when_aDescribedPlaceIsSaved() {
    // given
    UUID ownerId = insertUser(uniqueEmail("place-equipment"));
    Place place = repository.saveAndFlush(describedPlace(ownerId));

    // when: read back BY NAME through jdbc, not through the entity — an entity round trip passes
    // even when two same-typed columns are swapped, because the setter and getter share the
    // mistake. name and mode are read in the same query so a swap between the two varchars is
    // caught rather than incidentally missed.
    Map<String, Object> row =
        jdbc.queryForMap("SELECT name, mode, equipment FROM places WHERE id = ?", place.getId());

    // then
    // Postgres jsonb both reorders object keys (by length, then alphabetically — its canonical
    // storage form, not insertion order) and renders a space after ':' and ',' on the way back out
    // as text, so the substring below matches jsonb's own formatting rather than whatever
    // compact form the Jackson generation on the write side produced.
    assertThat(row.get("name")).isEqualTo("Home");
    assertThat(row.get("mode")).isEqualTo("DESCRIBED");
    assertThat(row.get("equipment").toString()).contains("\"kind\": \"LOADABLE_DUMBBELL\"");
  }

  @Test
  void should_defaultToInferredWithNoEquipment_when_aPlaceIsSeeded() {
    // given
    UUID ownerId = insertUser(uniqueEmail("place-seeded"));

    // when
    Place place = repository.saveAndFlush(seededPlace(ownerId));

    // then: the migration's DEFAULT is the state every existing row is in
    Map<String, Object> row =
        jdbc.queryForMap("SELECT name, mode, equipment FROM places WHERE id = ?", place.getId());
    assertThat(row.get("name")).isEqualTo("Home");
    assertThat(row.get("mode")).isEqualTo("INFERRED");
    assertThat(row.get("equipment")).isNull();
  }

  private static Place describedPlace(UUID ownerId) {
    Place place = seededPlace(ownerId);
    place.setMode(PlaceMode.DESCRIBED);
    place.setEquipment(
        List.of(
            RackEntryFixture.legacy(
                "LOADABLE_DUMBBELL",
                "COUNT",
                new BigDecimal("2.0"),
                2,
                null,
                null,
                null,
                List.of(
                    RackEntryFixture.kgPlate(new BigDecimal("2.0"), 4),
                    RackEntryFixture.kgPlate(new BigDecimal("1.0"), 8)),
                List.of(),
                List.of())));
    return place;
  }

  private static Place seededPlace(UUID ownerId) {
    Place place = new Place();
    place.setId(UuidV7.generate());
    place.setOwnerId(ownerId);
    place.setName("Home");
    return place;
  }

  // Follows the convention every other *MappingIT / *RootTouchedIT in this suite uses: a private
  // insertUser(email) helper paired with AbstractIntegrationTest#uniqueEmail, because this class is
  // not @Transactional and its rows outlive the test in the shared Testcontainers instance.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Place Mapping Probe");
    return id;
  }
}
