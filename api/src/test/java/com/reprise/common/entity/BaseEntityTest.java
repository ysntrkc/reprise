package com.reprise.common.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;

class BaseEntityTest {

  private static final class Probe extends SyncableEntity {}

  private static final class OtherProbe extends SyncableEntity {}

  @Test
  void should_beEqualById_when_idsMatch() {
    // given
    UUID id = UuidV7.generate();
    Probe first = new Probe();
    Probe second = new Probe();
    first.setId(id);
    second.setId(id);

    // when / then
    assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
  }

  @Test
  void should_notBeEqual_when_idsDiffer() {
    // given
    Probe first = new Probe();
    Probe second = new Probe();
    first.setId(UuidV7.generate());
    second.setId(UuidV7.generate());

    // when / then
    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void should_notBeEqualToAnyOther_when_idIsNull() {
    // given: a transient entity has no identity yet
    Probe first = new Probe();
    Probe second = new Probe();

    // when / then
    assertThat(first).isNotEqualTo(second).isEqualTo(first);
  }

  @Test
  void should_notBeEqual_when_comparedWithAnotherType() {
    // given
    Probe probe = new Probe();
    probe.setId(UuidV7.generate());

    // when / then
    assertThat(probe).isNotEqualTo(null).isNotEqualTo("not an entity");
  }

  @Test
  void should_notBeEqual_when_typesDifferButIdsMatch() {
    // given: identity is scoped to the entity type, not to the id alone
    UUID id = UuidV7.generate();
    Probe probe = new Probe();
    OtherProbe otherProbe = new OtherProbe();
    probe.setId(id);
    otherProbe.setId(id);

    // when / then
    assertThat(probe).isNotEqualTo(otherProbe);
  }

  @Test
  void should_reportDeleted_when_tombstoneIsSet() {
    // given
    Probe probe = new Probe();

    // when / then
    assertThat(probe.isDeleted()).isFalse();
    probe.setDeletedAt(Instant.parse("2026-08-10T09:00:00Z"));
    assertThat(probe.isDeleted()).isTrue();
  }

  @Test
  void should_leaveAuditFieldsUnset_when_entityIsConstructed() {
    // given: nothing populates timestamps or the version in the constructor. Auditing fills
    // them on persist through a Clock-backed DateTimeProvider, so tests can freeze time.
    UUID id = UuidV7.generate();
    Probe probe = new Probe();

    // when
    probe.setId(id);

    // then
    assertThat(probe.getId()).isEqualTo(id);
    assertThat(probe.getCreatedAt()).isNull();
    assertThat(probe.getUpdatedAt()).isNull();
    assertThat(probe.getVersion()).isNull();
  }

  @Test
  void should_keepTombstoneSeparateFromAuditTime_when_deletedAtIsSet() {
    // given: the tombstone is sync state, not a copy of the server-side updatedAt
    Instant tombstone = Instant.parse("2026-08-10T09:00:00Z");
    Probe probe = new Probe();

    // when
    probe.setDeletedAt(tombstone);

    // then
    assertThat(probe.getDeletedAt()).isEqualTo(tombstone);
    assertThat(probe.getUpdatedAt()).isNull();
  }
}
