package com.reprise.place;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.dto.RackEntryDto;
import com.reprise.place.dto.request.CreatePlaceRequest;
import com.reprise.place.dto.request.NativeEquipmentRemoval;
import com.reprise.place.dto.request.UpdatePlaceRequest;
import com.reprise.place.dto.response.PlaceResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class PlaceService implements PlaceSeeder {

  /**
   * Must stay identical to the VALUES list in V16__create_places.sql. A user who registered before
   * the migration and one who registered after have to end up with the same three names, or the two
   * seeding paths have silently forked.
   */
  private static final List<String> DEFAULT_NAMES = List.of("Gym", "Home", "Outdoor");

  private final PlaceRepository repository;
  private final Clock clock;
  private final PlaceMapper mapper;

  @Override
  @Transactional
  public void seedDefaults(UUID ownerId) {
    repository.saveAll(DEFAULT_NAMES.stream().map(name -> newPlace(ownerId, name)).toList());
  }

  /** Every one of the caller's own places, unarchived and undeleted, alphabetical by name. */
  @Transactional(readOnly = true)
  List<PlaceResponse> list(UUID userId) {
    return repository.findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(userId).stream()
        .map(mapper::toResponse)
        .toList();
  }

  /**
   * A new place, owned by the caller. {@code request.id()} is client-supplied and simply persisted
   * — unlike {@code PlaceSyncHandler}'s create branch, there is no existing-row ownership check
   * here, matching {@code RoutineService#create}: an id collision surfaces as {@code
   * DataIntegrityViolationException} at the database and {@code GlobalExceptionHandler} translates
   * it generically, the same path a colliding routine id already takes.
   */
  @Transactional(noRollbackFor = InvalidRequestException.class)
  PlaceResponse create(UUID userId, CreatePlaceRequest request) {
    return create(userId, request, null, false);
  }

  /**
   * {@code PlaceSyncHandler}'s entry point onto the same creation rules {@link #create(UUID,
   * CreatePlaceRequest)} enforces, plus the two fields that path never carries.
   *
   * <p>{@code clientUpdatedAt}: {@link CreatePlaceRequest}'s own javadoc explains why it has no
   * such component — a request that reaches {@code POST /api/v1/places} was never queued, so there
   * is nothing to substitute. A place named while genuinely offline arrives through the sync push
   * instead, and that mutation's own {@code clientUpdatedAt} has to land on the row somewhere —
   * this parameter is where, rather than forcing a field onto a record built for a caller that
   * never has one.
   *
   * <p>{@code archived}: {@link CreatePlaceRequest} does not accept it either, and for a REST
   * caller that is right — a place created through the UI is always active, the same rule {@code
   * ReplaceRoutineRequest}'s javadoc states for a different aggregate. An offline client is not so
   * constrained: it can create a place and archive it again before its outbox ever reaches the
   * server, and the single {@code UPSERT} mutation that eventually arrives is the only place that
   * final state can be read from. {@code PlaceSyncHandler} reads it directly off the mutation's own
   * payload rather than through {@link CreatePlaceRequest} — a narrow, deliberate exception to this
   * task's binding rule, justified because the field the REST contract deliberately excludes is
   * exactly the one the sync contract cannot.
   *
   * <p>{@code request.mode()} and {@code request.equipment()} are applied when present, exactly as
   * {@link #update(UUID, UUID, int, UpdatePlaceRequest, Instant)} applies them on an existing row —
   * but unlike that tri-state rule, there is no "leave unchanged" meaning on a brand-new {@link
   * Place}: absent simply leaves the freshly constructed entity at its own default ({@code
   * PlaceMode.INFERRED}, no equipment), which is exactly what skipping the write already achieves.
   */
  @Transactional(noRollbackFor = InvalidRequestException.class)
  PlaceResponse create(
      UUID userId, CreatePlaceRequest request, Instant clientUpdatedAt, boolean archived) {
    validateCommands(
        request.nativeEquipmentVersion(), request.equipment(), request.removeNativeEquipment());
    if (request.removeNativeEquipment() != null && !request.removeNativeEquipment().isEmpty()) {
      throw new InvalidRequestException("Native equipment cannot be removed on create");
    }
    PlaceMode mode = replacementMode(request.mode(), request.equipment(), PlaceMode.INFERRED);
    Place place = new Place();
    place.setId(request.id());
    place.setOwnerId(userId);
    place.setName(request.name());
    place.setArchived(archived);
    place.setClientUpdatedAt(clientUpdatedAt);
    place.setMode(mode);
    if (request.equipment() != null) {
      place.setEquipment(request.equipment());
    }
    return save(place, clientUpdatedAt);
  }

  /**
   * A rename and/or archive of one of the caller's own places, through {@code PATCH
   * /api/v1/places/{id}} and the sync push.
   *
   * <p>Not found, tombstoned and someone else's all answer the same 404 ({@link #require}): a
   * distinguishable refusal would tell the caller a stranger's place exists, as {@code
   * RoutineDetailReader#require} also holds. Ownership is resolved before the version is read, so a
   * stale {@code If-Match} on a stranger's row never hands back its real version — the guarantee
   * {@code PlaceSyncHandler}'s ownership-before-version ordering keeps for sync (FORBIDDEN, not
   * VERSION_MISMATCH).
   *
   * <p>{@code archived}, {@code mode} and {@code equipment} are tri-state: null leaves the column
   * alone, so a rename cannot wipe an unmentioned rack. With equipment present the mode follows the
   * final replacement (non-empty DESCRIBED, empty INFERRED), and a native entry leaves only through
   * an explicit validated {@code removeNativeEquipment} key (sub-project 46b).
   */
  // Malformed commands also throw before setters and must not poison a recovered sync transaction.
  // noRollbackFor: require() throws before any write, so ResourceNotFoundException needs nothing
  // named here. VersionConflictException is different — PlaceSyncHandler calls the five-argument
  // overload below directly (a proxied call, not a self-invocation, so its own noRollbackFor is
  // what governs), catches that exception and returns a normal MutationOutcome rather than letting
  // it escape. A caught-and-recovered exception still marks MutationApplier's REQUIRES_NEW
  // transaction rollback-only unless named here, so the commit at MutationApplier's return would
  // throw UnexpectedRollbackException regardless of what the handler returns — RoutineService
  // #replace's own noRollbackFor carries the identical argument. Named on this four-argument
  // overload too, even though no caller of it today needs the recovery, so the two overloads do not
  // silently diverge on the one property that matters most.
  @Transactional(noRollbackFor = {VersionConflictException.class, InvalidRequestException.class})
  PlaceResponse update(UUID userId, UUID placeId, int ifMatch, UpdatePlaceRequest request) {
    return update(userId, placeId, ifMatch, request, null);
  }

  /**
   * {@code PlaceSyncHandler}'s entry point onto the same update rules {@link #update(UUID, UUID,
   * int, UpdatePlaceRequest)} enforces, plus {@code clientUpdatedAt} — see {@link #create(UUID,
   * CreatePlaceRequest, Instant, boolean)}'s javadoc for why that field is a parameter here rather
   * than a component on {@link UpdatePlaceRequest} itself. {@code null} leaves the row's existing
   * value untouched, exactly as the four-argument overload above already does by never mentioning
   * the column.
   */
  @Transactional(noRollbackFor = {VersionConflictException.class, InvalidRequestException.class})
  PlaceResponse update(
      UUID userId, UUID placeId, int ifMatch, UpdatePlaceRequest request, Instant clientUpdatedAt) {
    Place place = require(userId, placeId);
    if (!place.getVersion().equals(ifMatch)) {
      throw new VersionConflictException(
          "Place changed while this write was in flight", place.getVersion());
    }
    validateCommands(
        request.nativeEquipmentVersion(), request.equipment(), request.removeNativeEquipment());
    List<RackEntryDto> equipment =
        request.equipment() == null ? null : replacement(place.getEquipment(), request);
    PlaceMode mode = replacementMode(request.mode(), equipment, place.getMode());
    place.setName(request.name());
    if (request.archived() != null) {
      place.setArchived(request.archived());
    }
    place.setMode(mode);
    if (equipment != null) {
      place.setEquipment(equipment);
    }
    if (clientUpdatedAt != null) {
      place.setClientUpdatedAt(clientUpdatedAt);
    }
    return save(place, clientUpdatedAt);
  }

  private PlaceResponse save(Place place, Instant clientUpdatedAt) {
    Integer versionBefore = place.getVersion();
    Place saved = repository.save(place);
    if (clientUpdatedAt != null) {
      repository.flush();
      repository.recordClientStampVersion(saved, versionBefore);
    }
    return mapper.toResponse(saved);
  }

  /**
   * The one place every write that replaces {@code places.equipment} decides what the replacement
   * is — the REST {@code PATCH} and the sync push both reach it through {@code update} (sub-project
   * 46a, D7).
   *
   * <p>Omission never removes native entries; only an explicit validated (kind, unit) command
   * excludes one from carry-over. Legacy entries keep replacement semantics.
   */
  private static List<RackEntryDto> replacement(
      List<RackEntryDto> stored, UpdatePlaceRequest request) {
    if (stored == null) {
      return request.equipment();
    }
    List<RackEntryDto> merged = new ArrayList<>(request.equipment());
    for (RackEntryDto entry : stored) {
      if (entry.unit() != null && !hasNative(merged, entry) && !removed(request, entry)) {
        merged.add(entry);
      }
    }
    return merged;
  }

  private static boolean removed(UpdatePlaceRequest request, RackEntryDto entry) {
    return request.removeNativeEquipment() != null
        && request.removeNativeEquipment().stream().anyMatch(key -> matchesKey(key, entry));
  }

  private static PlaceMode replacementMode(
      String requested, List<RackEntryDto> equipment, PlaceMode current) {
    if (equipment != null) {
      return equipment.isEmpty() ? PlaceMode.INFERRED : PlaceMode.DESCRIBED;
    }
    return requested == null ? current : PlaceMode.valueOf(requested);
  }

  private static void validateCommands(
      Integer marker, List<RackEntryDto> equipment, List<NativeEquipmentRemoval> removals) {
    if (marker != null && marker != 1) {
      throw new InvalidRequestException("Unsupported nativeEquipmentVersion");
    }
    if (removals == null || removals.isEmpty()) {
      return;
    }
    if (marker == null || equipment == null) {
      throw new InvalidRequestException("Native removals require marker 1 and equipment");
    }
    Set<NativeEquipmentRemoval> keys = new HashSet<>();
    for (NativeEquipmentRemoval key : removals) {
      validateRemovalKey(key);
      if (!keys.add(key) || equipment.stream().anyMatch(entry -> matchesKey(key, entry))) {
        throw new InvalidRequestException("Duplicate or contradictory native removal");
      }
    }
  }

  private static boolean matchesKey(NativeEquipmentRemoval key, RackEntryDto entry) {
    return key.kind().equals(entry.kind()) && key.unit().equals(entry.unit());
  }

  private static void validateRemovalKey(NativeEquipmentRemoval key) {
    if (key == null
        || key.kind() == null
        || !key.kind().matches("[A-Z_]{1,32}")
        || key.unit() == null
        || !key.unit().matches("kg|lb")) {
      throw new InvalidRequestException("Malformed native removal key");
    }
  }

  /**
   * Identity of a native entry is its {@code kind} and {@code unit}, never record equality: a
   * client that passes the JSON through returns {@code 20.0} as {@code 20}, and {@code BigDecimal}
   * equality would read that as a different entry and append a duplicate.
   */
  private static boolean hasNative(List<RackEntryDto> entries, RackEntryDto stored) {
    return entries.stream()
        .anyMatch(
            e ->
                e.unit() != null
                    && e.kind().equals(stored.kind())
                    && e.unit().equals(stored.unit()));
  }

  /**
   * A place the caller may modify: theirs, and not tombstoned. Anything else is 404 — the same
   * collapse {@code RoutineDetailReader#require} performs on routines, and for the identical
   * reason: a distinguishable refusal between "no such id" and "not yours" tells the caller a
   * stranger's place exists. Filtering {@code isDeleted()} here also stops {@link #update} from
   * editing and version-bumping a tombstoned place that {@link #list} already hides from the
   * caller.
   */
  private Place require(UUID userId, UUID placeId) {
    return repository
        .findById(placeId)
        .filter(place -> !place.isDeleted())
        .filter(place -> place.getOwnerId().equals(userId))
        .orElseThrow(() -> new ResourceNotFoundException("Place not found: " + placeId));
  }

  private Place newPlace(UUID ownerId, String name) {
    Place place = new Place();
    place.setId(UuidV7.generate());
    place.setOwnerId(ownerId);
    place.setName(name);
    place.setArchived(false);
    return place;
  }
}
