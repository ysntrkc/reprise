package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.common.entity.SyncableEntity;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.VersionConflictException;
import com.reprise.fixture.CapturedLog;
import com.reprise.place.dto.request.CreatePlaceRequest;
import com.reprise.place.dto.request.UpdatePlaceRequest;
import com.reprise.place.dto.response.PlaceResponse;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Unit coverage for places' side of the change feed — the direct analogue of {@code
 * RoutineSyncHandlerTest}, now that binding, the refusal branches and the {@code MALFORMED} catch
 * all live here rather than in {@code PlaceService}.
 */
class PlaceSyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID STRANGER = UuidV7.generate();
  private static final UUID PLACE_ID = UuidV7.generate();
  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-09-07T06:30:00Z");
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static final String PRIVATE_TEXT = "Left shoulder ached through every set";

  /**
   * The real Bean Validation engine, not a mock: {@code bind} runs the request record's own
   * constraints, and a stubbed validator would prove only that the handler calls something.
   */
  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private final PlaceRepository repository = mock(PlaceRepository.class);
  private final PlaceService service = mock(PlaceService.class);
  private final PlaceMapper mapper = mock(PlaceMapper.class);
  private final PlaceSyncHandler handler =
      new PlaceSyncHandler(repository, service, mapper, MAPPER, VALIDATOR);

  @Test
  void should_declareItsType_when_asked() {
    // given / when / then
    assertThat(handler.type()).isEqualTo(SyncEntityType.PLACE);
  }

  // ===================================================================================
  // create / update dispatch
  // ===================================================================================

  @Test
  void should_createThePlace_when_baseVersionIsNullAndTheRowDoesNotExist() {
    // given: the client asserts the row is new, and it really is
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null, "Iron Vault", false));

    // then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service)
        .create(
            eq(USER), any(CreatePlaceRequest.class), eq(CLIENT_UPDATED_AT), eq(false), eq(null));
  }

  @Test
  void should_useTheEnvelopeEntityId_when_creating() {
    // given
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());

    // when
    handler.apply(USER, upsert(null, "Iron Vault", false));

    // then: the id the client synced against, not the payload's own (possibly absent) id
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreatePlaceRequest>argThat(
                request -> PLACE_ID.equals(request.id())),
            eq(CLIENT_UPDATED_AT),
            eq(false),
            eq(null));
  }

  /**
   * The defect this class exists to close: {@code applyEnvelope} used to rebuild {@code
   * CreatePlaceRequest} from only {@code mutation.entityId()} and {@code request.name()},
   * discarding {@code mode} and {@code equipment} even though {@code bind} had already bound them.
   * A place described offline before its own create mutation ever drained would then reach {@code
   * PlaceService#create} with both fields silently dropped.
   */
  @Test
  void should_preserveModeAndEquipment_when_creating() {
    // given: a create payload naming both fields, exactly as the offline describe-before-sync
    // flow produces
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("id", PLACE_ID.toString());
    payload.put("name", "Iron Vault");
    payload.put("mode", "DESCRIBED");
    ObjectNode rack = MAPPER.createObjectNode();
    rack.put("kind", "BARBELL");
    rack.put("mode", "COUNT");
    rack.put("baseKg", 20);
    rack.put("implementCount", 1);
    payload.putArray("equipment").add(rack);

    // when
    handler.apply(USER, upsertOf(payload, null));

    // then: both fields survive the envelope substitution, not just the id
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreatePlaceRequest>argThat(
                request -> "DESCRIBED".equals(request.mode()) && request.equipment().size() == 1),
            eq(CLIENT_UPDATED_AT),
            eq(false),
            eq(null));
  }

  @Test
  void should_createAlreadyArchived_when_theOfflineCreatePayloadSaysSo() {
    // given: an offline client created and archived a place before its outbox ever synced —
    // CreatePlaceRequest itself cannot carry that, see PlaceService#create's own javadoc
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());

    // when
    handler.apply(USER, upsert(null, "Iron Vault", true));

    // then
    verify(service)
        .create(eq(USER), any(CreatePlaceRequest.class), eq(CLIENT_UPDATED_AT), eq(true), eq(null));
  }

  @Test
  void should_updateThePlace_when_baseVersionMatchesAnOwnedLiveRow() {
    // given: an ordinary, agreeing update — the row is confirmed live and owned before the write
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 5)));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(5, "Iron Vault", true));

    // then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service)
        .update(
            eq(USER),
            eq(PLACE_ID),
            eq(5),
            org.mockito.ArgumentMatchers.<UpdatePlaceRequest>argThat(
                request ->
                    "Iron Vault".equals(request.name()) && Boolean.TRUE.equals(request.archived())),
            eq(CLIENT_UPDATED_AT),
            eq(null));
  }

  // ===================================================================================
  // refusals — the ownership/version branches, now resolved in this class
  // ===================================================================================

  @Test
  void should_reportVersionMismatch_when_baseVersionIsNullAndTheOwnedRowExists() {
    // given: the client asserts the row is new, but the caller's own live row already has that id
    Place row = liveRow(USER, 7);
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(row));
    PlaceResponse response =
        new PlaceResponse(PLACE_ID, "Gym", false, PlaceMode.INFERRED, null, 7, null, null);
    when(mapper.toResponse(row)).thenReturn(response);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null, "Iron Vault", false));

    // then: refused without writing
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(7);
    assertThat(outcome.serverPayload()).isEqualTo(response);
    verify(service, never()).create(any(), any(), any(), anyBoolean(), any());
  }

  @Test
  void should_reportForbidden_when_aCreateNamesAnIdBelongingToAnotherUser() {
    // given: baseVersion null asserts "this id is new", but the id already belongs to a stranger
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(STRANGER, 3)));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null, "Iron Vault", false));

    // then: FORBIDDEN, not VERSION_MISMATCH — a version conflict would hand the caller the
    // stranger's PlaceResponse serialised inline as serverPayload
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverPayload()).isNull();
    verify(service, never()).create(any(), any(), any(), anyBoolean(), any());
  }

  @Test
  void should_reportNotFound_when_anUpdateNamesAnIdThatNeverExisted() {
    // given: an explicit baseVersion against an id with no row at all
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(0, "Iron Vault", false));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.NOT_FOUND);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
    verify(service, never()).update(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void should_reportForbidden_when_anUpdateTargetsAnotherUsersRow() {
    // given
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(STRANGER, 0)));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(0, "Iron Vault", false));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverPayload()).isNull();
    verify(service, never()).update(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void should_reportVersionMismatch_when_theServerRowMovedOn() {
    // given: an owned, live row, and the service itself refuses the stale baseVersion
    Place row = liveRow(USER, 4);
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(row));
    when(service.update(eq(USER), eq(PLACE_ID), eq(3), any(), eq(CLIENT_UPDATED_AT), eq(null)))
        .thenThrow(new VersionConflictException("stale", 4));
    PlaceResponse response =
        new PlaceResponse(PLACE_ID, "Gym", false, PlaceMode.INFERRED, null, 4, null, null);
    when(mapper.toResponse(row)).thenReturn(response);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(3, "Iron Vault", false));

    // then: a conflict, not an exception escaping into the batch loop
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(4);
    assertThat(outcome.serverPayload()).isEqualTo(response);
  }

  // ===================================================================================
  // MALFORMED — permanent, never APPLY_FAILED
  // ===================================================================================

  @Test
  void should_reportMalformed_when_upsertPayloadIsNull() {
    // given: a malformed push — UPSERT without a payload is not a version disagreement
    Mutation malformed =
        new Mutation(SyncEntityType.PLACE, SyncOperation.UPSERT, PLACE_ID, 1, null, null, null);

    // when
    MutationOutcome outcome = handler.apply(USER, malformed);

    // then: permanent, so MALFORMED — not APPLY_FAILED, which promises a retry can succeed
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }

  @Test
  void should_reportMalformed_when_thePayloadWillNotBind() {
    // given: an array where an object is expected — convertValue raises a databind failure
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 1)));
    Mutation malformed =
        new Mutation(
            SyncEntityType.PLACE,
            SyncOperation.UPSERT,
            PLACE_ID,
            1,
            CLIENT_UPDATED_AT,
            MAPPER.createArrayNode(),
            null);

    // when
    MutationOutcome outcome = handler.apply(USER, malformed);

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  @Test
  void should_reportMalformed_when_theNameIsBlank() {
    // given: a create whose payload's name is all whitespace — @NotBlank fires during bind
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null, "   ", false));

    // then: refused before any write, not persisted as a blank name
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).create(any(), any(), any(), anyBoolean(), any());
  }

  @Test
  void should_reportMalformed_when_anUpdatePayloadOmitsName() {
    // given: a rename-shaped payload that never names the field at all — today this reaches
    // setName(null), dies at flush, and is reported APPLY_FAILED, which ConflictReason's own
    // javadoc classifies as transient, so a client retries a permanent refusal forever
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 0)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("archived", false);
    Mutation malformed = upsertOf(payload, 0);

    // when
    MutationOutcome outcome = handler.apply(USER, malformed);

    // then: MALFORMED, permanent
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).update(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void should_reportMalformed_when_theServiceRefusesAFieldViolation() {
    // given
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 1)));
    when(service.update(eq(USER), eq(PLACE_ID), eq(1), any(), eq(CLIENT_UPDATED_AT), eq(null)))
        .thenThrow(
            new FieldViolationException(List.of(new FieldViolation("name", "must not be blank"))));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(1, "Iron Vault", false));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  @Test
  void should_logTheRefusedFieldsAndNotThePayload_when_aPushIsRefusedAsMalformed() {
    // given: a blank name, plus an unrelated field carrying free text no log line may ever repeat
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("name", "");
    payload.put("note", PRIVATE_TEXT);

    try (CapturedLog log = CapturedLog.raisingToDebug()) {
      // when
      MutationOutcome outcome = handler.apply(USER, upsertOf(payload, null));

      // then: all the client is told is that it is malformed — ConflictResponse has no errors array
      assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);

      // and: so the field paths reach an operator here instead
      assertThat(log.lines())
          .anyMatch(
              line -> line.contains("entityId=" + PLACE_ID) && line.contains("name must not"));

      // and: never what the user typed
      assertThat(log.lines()).noneMatch(line -> line.contains(PRIVATE_TEXT));

      // and: WARN, and the message rather than a stack
      assertThat(refusalIn(log))
          .satisfies(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN))
          .satisfies(event -> assertThat(event.getThrowableProxy()).isNull());
    }
  }

  @Test
  void should_letAConstraintViolationEscape_when_aCreateRacesAnExistingId() {
    // given: the pre-check saw nothing, but the insert loses a race to a concurrent create.
    // Unlike RoutineService#create — which flushes explicitly and translates the violation into
    // its own DuplicateResourceException — PlaceService#create calls plain repository.save() with
    // no flush and no translation of its own, so a colliding id never surfaces inside this method
    // call at all: Hibernate defers the INSERT to the transaction commit that happens after
    // PlaceSyncHandler#create has already returned MutationOutcome.applied(), and what escapes that
    // commit is a bare DataIntegrityViolationException — the same one GlobalExceptionHandler's own
    // @ExceptionHandler(DataIntegrityViolationException.class) answers 409 DUPLICATE_RESOURCE to on
    // the REST path. There is no throw site for DuplicateResourceException anywhere in
    // com.reprise.place; a test that stubbed one would pin a guarantee about a path that does not
    // exist. This is why the collision is invisible to `apply` and its callers even in a mocked
    // unit test: the real failure mode is a proxy-boundary commit exception, not a value returned
    // from a method call, so the closest a mock can get is the same shape apply() must still not
    // catch: an unrecognised RuntimeException.
    //
    // spec §3.3: transient, not MALFORMED, so this is NOT caught here; SyncService's catch-all
    // reports it APPLY_FAILED, and the loser's own next attempt converges on VERSION_MISMATCH.
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());
    DataIntegrityViolationException raced =
        new DataIntegrityViolationException("duplicate key value violates unique constraint");
    when(service.create(eq(USER), any(), any(), anyBoolean(), eq(null))).thenThrow(raced);

    // when / then
    assertThatThrownBy(() -> handler.apply(USER, upsert(null, "Iron Vault", false)))
        .isSameAs(raced);
  }

  @Test
  void should_letIllegalArgumentExceptionEscape_when_itIsNotThrownByBind() {
    // given: apply()'s catch does not name IllegalArgumentException at all — bind() narrows its
    // own try to objectMapper.convertValue and rethrows InvalidRequestException instead, so an
    // IllegalArgumentException raised anywhere else beneath apply must propagate rather than be
    // misreported MALFORMED
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 1)));
    IllegalArgumentException fault = new IllegalArgumentException("not a bind failure");
    when(service.update(eq(USER), eq(PLACE_ID), eq(1), any(), any(), eq(null))).thenThrow(fault);

    // when / then
    assertThatThrownBy(() -> handler.apply(USER, upsert(1, "Iron Vault", false))).isSameAs(fault);
  }

  // ===================================================================================
  // pull() / oldestTombstone() / latestChange() — unaffected by this rewrite
  // ===================================================================================

  @Test
  void should_mapTheLiveRowThroughThePlaceMapper_when_pulling() {
    // given: a single live row
    Place row = feedRow(PLACE_ID, Instant.parse("2026-09-07T09:00:00Z"));
    when(repository.findChangedForOwner(eq(USER), eq(Instant.EPOCH), any(), any()))
        .thenReturn(List.of(row));
    PlaceResponse response =
        new PlaceResponse(PLACE_ID, "Iron Vault", false, PlaceMode.INFERRED, null, 0, null, null);
    when(mapper.toResponse(row)).thenReturn(response);

    // when
    List<SyncRecord> page = handler.pull(USER, null, 50);

    // then: the mapped response, not the entity itself — never expose entities past this layer
    assertThat(page)
        .singleElement()
        .satisfies(
            record -> {
              assertThat(record.entityType()).isEqualTo(SyncEntityType.PLACE);
              assertThat(record.entityId()).isEqualTo(PLACE_ID);
              assertThat(record.payload()).isEqualTo(response);
              assertThat(record.tombstone()).isFalse();
            });
  }

  @Test
  void should_omitThePayload_when_theRowIsTombstoned() {
    // given: a pulled row carrying a deletedAt — unreachable in practice (places are archived), but
    // the
    // mapping still has to answer correctly if a row ever arrives this way
    Place row = feedRow(PLACE_ID, Instant.parse("2026-09-07T09:00:00Z"));
    row.setDeletedAt(Instant.parse("2026-09-07T09:05:00Z"));
    when(repository.findChangedForOwner(eq(USER), any(), any(), any())).thenReturn(List.of(row));

    // when
    List<SyncRecord> page = handler.pull(USER, null, 50);

    // then: the client needs only the id to drop its local copy, nothing more
    assertThat(page).singleElement().satisfies(r -> assertThat(r.payload()).isNull());
    verify(mapper, never()).toResponse(any());
  }

  @Test
  void should_returnTheOldestTombstone_when_asked() {
    // given
    Instant oldest = Instant.parse("2026-01-01T00:00:00Z");
    when(repository.findOldestTombstone(USER)).thenReturn(Optional.of(oldest));

    // when
    Optional<Instant> result = handler.oldestTombstone(USER);

    // then
    assertThat(result).contains(oldest);
  }

  @Test
  void should_returnTheLatestChange_when_asked() {
    // given
    Instant newest = Instant.parse("2026-09-07T09:00:00Z");
    when(repository.findLatestChange(USER)).thenReturn(Optional.of(newest));

    // when
    Optional<Instant> result = handler.latestChange(USER);

    // then: the newest updatedAt, which pull() cannot supply — that walk is ascending, so its
    // first row is the oldest one still visible rather than the latest change
    assertThat(result).contains(newest);
  }

  @Test
  void should_returnNothing_when_theUserHasNoRowsAtAll() {
    // given
    when(repository.findLatestChange(USER)).thenReturn(Optional.empty());

    // when / then: null all the way up to latestChangeAt, not an epoch standing in for "never"
    assertThat(handler.latestChange(USER)).isEmpty();
  }

  @Test
  void should_preserveNativeCommands_when_substitutingTheCreateEnvelope() {
    when(repository.findById(PLACE_ID)).thenReturn(Optional.empty());
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("name", "Gym");
    payload.put("nativeEquipmentVersion", 1);
    payload.putArray("removeNativeEquipment");
    handler.apply(USER, upsertOf(payload, null));
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreatePlaceRequest>argThat(
                request -> {
                  JsonNode bound = MAPPER.valueToTree(request);
                  return bound.path("nativeEquipmentVersion").asInt() == 1
                      && bound.path("removeNativeEquipment").isArray();
                }),
            eq(CLIENT_UPDATED_AT),
            eq(false),
            eq(null));
  }

  @Test
  void should_reportMalformed_when_theMarkerIsUnsupported() {
    when(repository.findById(PLACE_ID)).thenReturn(Optional.of(liveRow(USER, 0)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("name", "Gym");
    payload.put("nativeEquipmentVersion", 2);
    assertThat(handler.apply(USER, upsertOf(payload, 0)).reason())
        .isEqualTo(ConflictReason.MALFORMED);
  }

  // ------------------------------------------------------------------------------- fixtures

  private static Place feedRow(UUID id, Instant updatedAt) {
    Place place = new Place();
    place.setId(id);
    place.setOwnerId(USER);
    place.setUpdatedAt(updatedAt);
    return place;
  }

  private static Place liveRow(UUID owner, int version) {
    Place place = new Place();
    place.setId(PLACE_ID);
    place.setOwnerId(owner);
    place.setName("Gym");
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

  private static ILoggingEvent refusalIn(CapturedLog log) {
    return log.events().stream()
        .filter(event -> event.getFormattedMessage().startsWith("Sync mutation refused"))
        .reduce((first, second) -> fail("more than one refusal was logged"))
        .orElseGet(() -> fail("no refusal was logged"));
  }

  private static Mutation upsertOf(JsonNode payload, Integer baseVersion) {
    return new Mutation(
        SyncEntityType.PLACE,
        SyncOperation.UPSERT,
        PLACE_ID,
        baseVersion,
        CLIENT_UPDATED_AT,
        payload,
        null);
  }

  private static Mutation upsert(Integer baseVersion, String name, boolean archived) {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("id", PLACE_ID.toString());
    payload.put("name", name);
    payload.put("archived", archived);
    return upsertOf(payload, baseVersion);
  }
}
