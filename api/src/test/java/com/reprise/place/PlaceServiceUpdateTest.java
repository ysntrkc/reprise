package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.entity.SyncableEntity;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.fixture.RackEntryFixture;
import com.reprise.place.dto.RackEntryDto;
import com.reprise.place.dto.request.UpdatePlaceRequest;

/**
 * Unit coverage for {@link PlaceService#update} — both overloads share this one implementation, so
 * a property pinned here holds for the REST {@code PATCH} path and for {@code PlaceSyncHandler}'s
 * push path alike. {@code PlaceServiceTest} is this class's twin for {@link PlaceService#create}.
 *
 * <p>Neither property pinned here is reachable from {@code PlaceControllerTest}: that class mocks
 * {@code PlaceService} and is simply told what to throw, so nothing there exercises the real
 * ordering between the ownership and version checks, or the real null-guard on {@code archived}.
 * Both were found, by mutation, to survive the full 1516-test gate before this class existed.
 */
class PlaceServiceUpdateTest {

  private static final UUID OWNER = UuidV7.generate();
  private static final UUID STRANGER = UuidV7.generate();
  private static final UUID PLACE_ID = UuidV7.generate();

  private final PlaceRepository repository = mock(PlaceRepository.class);
  private final Clock clock = Clock.fixed(Instant.parse("2026-09-07T12:00:00Z"), ZoneOffset.UTC);
  private final PlaceMapper mapper = mock(PlaceMapper.class);
  private final PlaceService service = new PlaceService(repository, clock, mapper);

  /**
   * CRITICAL 1's guard. A stranger's place, at some real version, is pushed a deliberately
   * <b>mismatching</b> {@code If-Match} — deliberately mismatching, because Task 6's own first
   * attempt at this exact guard used a <em>matching</em> version and proved nothing: a
   * version-first implementation coincidentally lands on the same answer when the versions happen
   * to agree. If ownership were checked only after the version, this update would answer 409
   * carrying the stranger's real version number instead of 404.
   */
  @Test
  void should_return404NotVersionConflict_when_updatingAStrangersPlaceWithAStaleIfMatch() {
    // given: a stranger's row at version 5, well past the caller's stale If-Match of 0
    Place stranger = existingPlace(STRANGER, 5, "Their Secret Gym");
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(stranger));

    // when / then
    assertThatThrownBy(
            () ->
                service.update(
                    OWNER,
                    PLACE_ID,
                    0,
                    new UpdatePlaceRequest("Iron Vault", null, null, null, null, null),
                    null,
                    null))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  /**
   * Carried in from Task 7a's review: {@link PlaceService#require}'s {@code !place.isDeleted()}
   * filter had no test on the update path — {@code PlaceFinderIT}'s tombstone case covers {@code
   * list} only. Latent today, because nothing sets {@code places.deleted_at} — pinned before
   * something reaches it, the way this whole sub-project's history argues an untested branch should
   * be.
   */
  @Test
  void should_throwResourceNotFound_when_theCallersOwnPlaceIsTombstoned() {
    // given: the caller's own place, but soft-deleted
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setDeletedAt(Instant.parse("2026-09-01T00:00:00Z"));
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));

    // when / then: the same 404 collapse as "no such id" and "not yours" — a distinguishable
    // refusal would tell the caller a tombstoned place of their own still exists to write to
    assertThatThrownBy(
            () ->
                service.update(
                    OWNER,
                    PLACE_ID,
                    0,
                    new UpdatePlaceRequest("Renamed Gym", null, null, null, null, null),
                    null,
                    null))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  /**
   * CRITICAL 2's guard. A caller renames an already-archived place without mentioning {@code
   * archived} at all — the exact "rename-only patch" {@link UpdatePlaceRequest}'s own javadoc says
   * must never silently un-archive.
   */
  @Test
  void should_leaveArchivedUnchanged_when_theRequestOmitsIt() {
    // given: the caller's own place, already archived
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setArchived(true);
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));

    // when
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Renamed Gym", null, null, null, null, null),
        null,
        null);

    // then: written onto the entity that will be flushed, not a fresh copy
    assertThat(place.getName()).isEqualTo("Renamed Gym");
    assertThat(place.isArchived()).isTrue();
    verify(repository).save(place);
  }

  /**
   * The tri-state rule {@link UpdatePlaceRequest}'s own javadoc states for {@code mode} and {@code
   * equipment}: absent means "no change requested", the same guarantee CRITICAL 2 pins for {@code
   * archived} above. A caller renaming a described place without repeating its rack must not wipe
   * it.
   */
  @Test
  void should_leaveModeAndEquipmentUnchanged_when_theRequestOmitsThem() {
    // given: a place already described, with a rack on file
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setMode(PlaceMode.DESCRIBED);
    RackEntryDto rack =
        RackEntryFixture.legacy(
            "BARBELL", "COUNT", BigDecimal.valueOf(20), 1, null, null, null, null, null, null);
    place.setEquipment(List.of(rack));
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));

    // when: a rename-only patch, mode and equipment both absent
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Renamed Gym", null, null, null, null, null),
        null,
        null);

    // then: the rack survives the rename
    assertThat(place.getMode()).isEqualTo(PlaceMode.DESCRIBED);
    assertThat(place.getEquipment()).containsExactly(rack);
  }

  @Test
  void should_leaveModeAlone_when_aRenameOmitsEquipmentOnAnEmptyDescribedPlace() {
    // given: a place stored DESCRIBED with an empty rack
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setMode(PlaceMode.DESCRIBED);
    place.setEquipment(List.of());
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));

    // when: a rename-only patch
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Renamed Gym", null, null, null, null, null),
        null,
        null);

    // then: absent equipment leaves the mode untouched, not derived from the stored list
    assertThat(place.getMode()).isEqualTo(PlaceMode.DESCRIBED);
  }

  @Test
  void should_honourARequestedMode_when_equipmentIsAbsent() {
    // given: a place with a rack on file
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setMode(PlaceMode.DESCRIBED);
    place.setEquipment(
        List.of(
            RackEntryFixture.legacy(
                "BARBELL",
                "COUNT",
                BigDecimal.valueOf(20),
                1,
                null,
                null,
                null,
                null,
                null,
                null)));
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));

    // when: a mode-only patch
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, "INFERRED", null, null, null),
        null,
        null);

    // then
    assertThat(place.getMode()).isEqualTo(PlaceMode.INFERRED);
  }

  /**
   * The other half of the tri-state: a non-null value is written, exactly as {@code archived} is.
   */
  @Test
  void should_applyModeAndEquipment_when_theRequestNamesThem() {
    // given: a place that has never been described
    Place place = existingPlace(OWNER, 0, "Old Gym");
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));
    RackEntryDto rack =
        RackEntryFixture.legacy(
            "BARBELL", "COUNT", BigDecimal.valueOf(20), 1, null, null, null, null, null, null);

    // when
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, "DESCRIBED", List.of(rack), null, null),
        null,
        null);

    // then
    assertThat(place.getMode()).isEqualTo(PlaceMode.DESCRIBED);
    assertThat(place.getEquipment()).containsExactly(rack);
  }

  private static RackEntryDto legacyRack(String kind) {
    return RackEntryFixture.legacy(
        kind, "COUNT", BigDecimal.valueOf(20), 1, null, null, null, null, null, null);
  }

  private static RackEntryDto poundRack(String kind) {
    return new RackEntryDto(
        kind,
        "COUNT",
        null,
        1,
        null,
        null,
        null,
        List.of(),
        null,
        null,
        "lb",
        BigDecimal.valueOf(45),
        null,
        null,
        null);
  }

  private Place describedPlace(RackEntryDto... stored) {
    Place place = existingPlace(OWNER, 0, "Old Gym");
    place.setMode(PlaceMode.DESCRIBED);
    place.setEquipment(List.of(stored));
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(place));
    return place;
  }

  @Test
  void should_carryOverStoredNativeEntries_when_aWriteLacksThem() {
    // given: a stored pound barbell and kg dumbbell; an old client re-sent only the kg one
    RackEntryDto pounds = poundRack("BARBELL");
    RackEntryDto kg = legacyRack("LOADABLE_DUMBBELL");
    Place place = describedPlace(kg, pounds);

    // when
    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Renamed", null, null, List.of(kg), null, null),
        null,
        null);

    // then: the native entry is appended after the incoming ones
    assertThat(place.getEquipment()).containsExactly(kg, pounds);
  }

  @Test
  void should_carryOverNativeEntries_when_aWriteClearsTheRack() {
    RackEntryDto pounds = poundRack("BARBELL");
    Place place = describedPlace(legacyRack("CABLE"), pounds);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, null, List.of(), null, null),
        null,
        null);

    assertThat(place.getEquipment()).containsExactly(pounds);
  }

  @Test
  void should_notDuplicateANativeEntry_when_theWriteAlreadyCarriesIt() {
    RackEntryDto pounds = poundRack("BARBELL");
    Place place = describedPlace(pounds);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, null, List.of(pounds), null, null),
        null,
        null);

    assertThat(place.getEquipment()).containsExactly(pounds);
  }

  @Test
  void should_notDuplicateANativeEntry_when_thePassThroughDiffersOnlyInBigDecimalScale() {
    // given: stored base 20.0; the client's JSON pass-through comes back as 20
    RackEntryDto stored =
        new RackEntryDto(
            "BARBELL",
            "COUNT",
            null,
            1,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            "lb",
            new BigDecimal("20.0"),
            null,
            null,
            null);
    RackEntryDto incoming =
        new RackEntryDto(
            "BARBELL",
            "COUNT",
            null,
            1,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            "lb",
            new BigDecimal("20"),
            null,
            null,
            null);
    Place place = describedPlace(stored);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, null, List.of(incoming), null, null),
        null,
        null);

    assertThat(place.getEquipment()).hasSize(1);
  }

  @Test
  void should_carryOverANativeEntry_when_onlyAnotherUnitOfTheSameKindIsIncoming() {
    RackEntryDto pounds = poundRack("BARBELL");
    RackEntryDto kgBarbell = legacyRack("BARBELL");
    Place place = describedPlace(pounds);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, null, List.of(kgBarbell), null, null),
        null,
        null);

    assertThat(place.getEquipment()).containsExactly(kgBarbell, pounds);
  }

  @Test
  void should_notTouchEquipment_when_aWriteOmitsIt() {
    RackEntryDto pounds = poundRack("BARBELL");
    Place place = describedPlace(pounds);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Renamed", null, null, null, null, null),
        null,
        null);

    assertThat(place.getEquipment()).containsExactly(pounds);
  }

  @Test
  void should_addNothing_when_theStoredRackIsAllLegacy() {
    RackEntryDto kg = legacyRack("BARBELL");
    Place place = describedPlace(kg);

    service.update(
        OWNER,
        PLACE_ID,
        0,
        new UpdatePlaceRequest("Old Gym", null, null, List.of(), null, null),
        null,
        null);

    assertThat(place.getEquipment()).isEmpty();
  }

  private UpdatePlaceRequest command(String fields) {
    return new tools.jackson.databind.ObjectMapper()
        .readValue(
            "{\"name\":\"Changed\",\"archived\":true," + fields + "}", UpdatePlaceRequest.class);
  }

  @Test
  void should_reconcileMode_when_markedOmissionRetainsNativeEquipment() {
    Place place = describedPlace(poundRack("BARBELL"));
    service.update(
        OWNER,
        PLACE_ID,
        0,
        command("\"mode\":\"INFERRED\",\"equipment\":[],\"nativeEquipmentVersion\":1"),
        null,
        null);
    assertThat(place.getEquipment()).hasSize(1);
    assertThat(place.getMode()).isEqualTo(PlaceMode.DESCRIBED);
  }

  @Test
  void should_removeOnlyNamedNativeKey_when_currentOuterVersionAuthorizesIt() {
    RackEntryDto other = poundRack("LOADABLE_DUMBBELL");
    Place place = describedPlace(poundRack("BARBELL"), other);
    service.update(
        OWNER,
        PLACE_ID,
        0,
        command(
            "\"equipment\":[],\"nativeEquipmentVersion\":1,"
                + "\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]"),
        null,
        null);
    assertThat(place.getEquipment()).containsExactly(other);
    assertThat(place.getMode()).isEqualTo(PlaceMode.DESCRIBED);
  }

  @Test
  void should_beInferred_when_removingTheLastNativeEntry() {
    Place place = describedPlace(poundRack("BARBELL"));
    service.update(
        OWNER,
        PLACE_ID,
        0,
        command(
            "\"mode\":\"DESCRIBED\",\"equipment\":[],\"nativeEquipmentVersion\":1,"
                + "\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]"),
        null,
        null);
    assertThat(place.getEquipment()).isEmpty();
    assertThat(place.getMode()).isEqualTo(PlaceMode.INFERRED);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {
        "\"equipment\":[],\"nativeEquipmentVersion\":2",
        "\"equipment\":[],\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
        "\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
        "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"},{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
        "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\"}]",
        "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[null]",
        "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"barbell\",\"unit\":\"oz\"}]",
        "\"equipment\":[{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"unit\":\"lb\",\"base\":45,\"implementCount\":1}],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]"
      })
  void should_refuseMalformedCommandsBeforeAnySetter(String fields) {
    Place place = describedPlace(poundRack("BARBELL"));
    assertThatThrownBy(() -> service.update(OWNER, PLACE_ID, 0, command(fields), null, null))
        .isInstanceOf(com.reprise.exception.InvalidRequestException.class);
    assertThat(place.getName()).isEqualTo("Old Gym");
    assertThat(place.isArchived()).isFalse();
    assertThat(place.getEquipment()).containsExactly(poundRack("BARBELL"));
    org.mockito.Mockito.verify(repository, org.mockito.Mockito.never())
        .save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void should_checkOuterVersionBeforeCommandsOrSetters() {
    Place place = describedPlace(poundRack("BARBELL"));
    assertThatThrownBy(
            () ->
                service.update(
                    OWNER,
                    PLACE_ID,
                    99,
                    command("\"equipment\":[],\"nativeEquipmentVersion\":2"),
                    null,
                    null))
        .isInstanceOf(com.reprise.exception.VersionConflictException.class);
    assertThat(place.getName()).isEqualTo("Old Gym");
    assertThat(place.isArchived()).isFalse();
    assertThat(place.getEquipment()).hasSize(1);
  }

  private static Place existingPlace(UUID ownerId, int version, String name) {
    Place place = new Place();
    place.setId(PLACE_ID);
    place.setOwnerId(ownerId);
    place.setName(name);
    place.setArchived(false);
    return withVersion(place, version);
  }

  /** {@code version} has no public setter ({@code @Version} is Hibernate-managed); reflection. */
  private static Place withVersion(Place place, int version) {
    try {
      Field field = SyncableEntity.class.getDeclaredField("version");
      field.setAccessible(true);
      field.set(place, version);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
    return place;
  }
}
