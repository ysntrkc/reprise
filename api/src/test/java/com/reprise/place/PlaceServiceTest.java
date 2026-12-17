package com.reprise.place;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.fixture.RackEntryFixture;
import com.reprise.place.dto.RackEntryDto;
import com.reprise.place.dto.request.CreatePlaceRequest;

/**
 * Unit coverage for {@link PlaceService#create} — the REST {@code POST} path and {@code
 * PlaceSyncHandler}'s sync push path, which now share this one method rather than each holding
 * their own copy of the write. {@code PlaceServiceUpdateTest} is this class's twin for {@link
 * PlaceService#update}.
 */
class PlaceServiceTest {

  private static final UUID OWNER = UuidV7.generate();
  private static final UUID PLACE_ID = UuidV7.generate();

  private final PlaceRepository repository = mock(PlaceRepository.class);
  private final Clock clock = Clock.fixed(Instant.parse("2026-09-07T12:00:00Z"), ZoneOffset.UTC);
  private final PlaceMapper mapper = mock(PlaceMapper.class);
  private final PlaceService service = new PlaceService(repository, clock, mapper);

  @Test
  void should_leaveClientUpdatedAtNull_when_createdThroughTheRestPath() {
    // given: POST /api/v1/places never carries a clientUpdatedAt — CreatePlaceRequest's own
    // javadoc explains why a request that reaches this endpoint was never queued

    // when
    service.create(
        OWNER,
        new CreatePlaceRequest(PLACE_ID, "Iron Vault", null, null, null, null),
        null,
        false,
        null);

    // then
    verify(repository)
        .save(
            argThat(
                (Place place) ->
                    place.getId().equals(PLACE_ID)
                        && place.getOwnerId().equals(OWNER)
                        && place.getName().equals("Iron Vault")
                        && !place.isArchived()
                        && place.getClientUpdatedAt() == null));
  }

  @Test
  void should_writeClientUpdatedAt_when_createdThroughTheSyncPushPath() {
    // given: PlaceSyncHandler passes the mutation's clientUpdatedAt — the row was named offline.
    Instant clientTime = Instant.parse("2026-09-05T06:00:00Z");

    // when
    service.create(
        OWNER,
        new CreatePlaceRequest(PLACE_ID, "Iron Vault", null, null, null, null),
        clientTime,
        false,
        null);

    // then
    verify(repository)
        .save(
            argThat(
                (Place place) ->
                    place.getId().equals(PLACE_ID)
                        && clientTime.equals(place.getClientUpdatedAt())));
  }

  @Test
  void should_writeArchivedTrue_when_anOfflineClientCreatedAndArchivedBeforeSyncing() {
    // given: PlaceService#create's own javadoc explains why this is the one field the sync push
    // reads outside CreatePlaceRequest — a REST create is always active, an offline one need not be
    Instant clientTime = Instant.parse("2026-09-05T06:00:00Z");

    // when
    service.create(
        OWNER,
        new CreatePlaceRequest(PLACE_ID, "Iron Vault", null, null, null, null),
        clientTime,
        true,
        null);

    // then
    verify(repository)
        .save(argThat((Place place) -> place.getId().equals(PLACE_ID) && place.isArchived()));
  }

  /**
   * The defect this class exists to close: a place described offline before its own create mutation
   * ever drained used to lose both fields silently — {@code CreatePlaceRequest} carried only {@code
   * id} and {@code name}, so {@code PlaceSyncHandler}'s create branch discarded {@code mode} and
   * {@code equipment} and the next pull overwrote the local mirror with {@code INFERRED} and no
   * rack. Mirrors {@code PlaceServiceUpdateTest
   * #should_applyModeAndEquipment_when_theRequestNamesThem} for the create path.
   */
  @Test
  void should_applyModeAndEquipment_when_theRequestNamesThem() {
    // given
    RackEntryDto rack =
        RackEntryFixture.legacy(
            "BARBELL", "COUNT", BigDecimal.valueOf(20), 1, null, null, null, null, null, null);

    // when
    service.create(
        OWNER,
        new CreatePlaceRequest(PLACE_ID, "Iron Vault", "DESCRIBED", List.of(rack), null, null),
        null,
        false,
        null);

    // then
    verify(repository)
        .save(
            argThat(
                (Place place) ->
                    place.getMode() == PlaceMode.DESCRIBED
                        && place.getEquipment().equals(List.of(rack))));
  }

  /** The other half: absent leaves the entity at its own default, not a null write. */
  @Test
  void should_leaveTheEntityDefault_when_theRequestOmitsModeAndEquipment() {
    // when
    service.create(
        OWNER,
        new CreatePlaceRequest(PLACE_ID, "Iron Vault", null, null, null, null),
        null,
        false,
        null);

    // then
    verify(repository)
        .save(
            argThat(
                (Place place) ->
                    place.getMode() == PlaceMode.INFERRED && place.getEquipment() == null));
  }

  @Test
  void should_refuseNativeRemovals_when_creating() {
    CreatePlaceRequest request =
        new tools.jackson.databind.ObjectMapper()
            .readValue(
                "{\"id\":\""
                    + PLACE_ID
                    + "\",\"name\":\"Gym\",\"equipment\":[],"
                    + "\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]}",
                CreatePlaceRequest.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> service.create(OWNER, request, null, false, null))
        .isInstanceOf(com.reprise.exception.InvalidRequestException.class);
    org.mockito.Mockito.verify(repository, org.mockito.Mockito.never())
        .save(org.mockito.ArgumentMatchers.any());
  }
}
