package com.reprise.routine;

import java.util.UUID;
import java.util.function.Consumer;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.PatchRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;

/**
 * The boundary between a request's <em>routine-level</em> fields and the {@code routines} row they
 * become: which version may write them at all, what each kind of request writes, and how a brand
 * new row is built — from a create payload, or by copying an existing row.
 *
 * <p>Separate from {@link RoutineService} because that class orchestrates — it resolves the
 * routine, sequences the payload rules, writes through the repositories and maps the response — and
 * one class cannot also carry every field rule and stay inside the 300-line limit Checkstyle
 * enforces. Separate from {@link RoutineExerciseReconciler} because that class is the exercise
 * <em>child's</em> boundary — from a payload entry or from another child being copied — and writes
 * {@code routine_exercises}. Nothing here ever looks at a child. The two names say which half of
 * the aggregate each one owns, so there is no judgement call about where the next field rule goes.
 *
 * <p><b>The methods are {@code static} for the reason {@link RoutineExerciseReconciler}'s are</b>,
 * and it is the property that made this class movable without touching a test: a rule reached
 * through an injected collaborator is a rule the write paths' own unit tests cannot exercise,
 * because those tests mock the collaborator and a mocked call enforces nothing. A static call
 * cannot be stubbed, so {@code create}, {@code replace}, {@code patch}, {@code delete} and {@code
 * duplicate} each run the real check under their own tests.
 */
final class RoutineFieldWriter {

  /**
   * The name PostgreSQL gives the primary key of {@code routines} — {@code <table>_pkey}, verified
   * against a real server rather than assumed. {@code RoutineCreateIT} pins it end to end, because
   * a unit test can only assert against the name this constant already holds.
   */
  private static final String ROUTINES_PRIMARY_KEY = "routines_pkey";

  /** {@code routines.name} is {@code varchar(120)}; a duplicate's suffix has to fit inside it. */
  private static final int MAX_NAME_LENGTH = 120;

  private static final String COPY_SUFFIX = " (copy)";

  /** What is left for the source name once the suffix is reserved: 120 − 7 = 113. */
  private static final int TRUNCATED_NAME_LENGTH = MAX_NAME_LENGTH - COPY_SUFFIX.length();

  private RoutineFieldWriter() {}

  /**
   * One {@code If-Match}, and it is on the routine. The children carry {@code version} columns of
   * their own but have no endpoint and no independent addressing, so two clients editing different
   * exercises of one routine conflict — which is what an aggregate means, and is intended. Equality
   * rather than {@code <=}: a version the row has never reached is as wrong as a stale one, and
   * accepting it would let a client write against a routine it has never seen.
   */
  static void requireVersion(Routine routine, int ifMatch) {
    if (routine.getVersion() != ifMatch) {
      throw new VersionConflictException("Routine has changed", routine.getVersion());
    }
  }

  /**
   * Every field a replacement names, <b>including the ones it leaves out</b>. A description the
   * request omits is blanked and an absent {@code archived} means active, because that is what
   * replacing a resource is; the client that wants to change one field alone has {@code PATCH}.
   *
   * <p>{@code ownerId} and {@code originRoutineId} are absent and must be: the owner is the
   * authenticated caller and the origin records where a copy came from. {@code clientUpdatedAt} is
   * stored exactly as sent — conflict resolution will compare it, and a server instant substituted
   * here would resolve every later conflict the wrong way round.
   *
   * <p>{@code resolvedPlaceId} arrives already resolved, not a {@link PlaceLinkResolver} to call
   * here: {@link RoutineReplaceWriter#replace} resolves it up front, ahead of the reconciler and
   * every child write, so a foreign or absent place refuses the whole replacement before anything
   * is touched — this method only writes what it is handed and cannot itself throw {@link
   * com.reprise.place.PlaceLinkException}.
   */
  static void apply(Routine routine, ReplaceRoutineRequest request, UUID resolvedPlaceId) {
    routine.setName(request.name());
    routine.setDescription(request.description());
    routine.setPlaceId(resolvedPlaceId);
    routine.setArchived(Boolean.TRUE.equals(request.archived()));
    routine.setClientUpdatedAt(request.clientUpdatedAt());
  }

  /**
   * Every field a patch names, <b>and none it leaves out</b> — the exact opposite of the method
   * above, and the whole difference between {@code PUT} and {@code PATCH}. A null here is a field
   * the client did not mention, so blanking it would discard data nobody asked to remove. Same
   * shape as {@code ExerciseCatalogService.apply}, which is the catalogue's partial update.
   *
   * <p>{@code archived} runs through the same guard as the rest and is not special-cased: the
   * request's {@link Boolean} is null when absent, so {@code false} reaches {@code setArchived} and
   * un-archives. A {@code Boolean.TRUE.equals(…)} reading here — correct in {@link #apply(Routine,
   * ReplaceRoutineRequest, UUID)}, where absent means active — would silently drop every un-archive
   * request, and there is no other route back: a {@code PUT} takes the exercise list with it.
   *
   * <p>Nothing touches the exercise list, and nothing here could: {@link PatchRoutineRequest} has
   * no such field. That is the rule being carried by the type rather than by a check.
   */
  static void apply(Routine routine, PatchRoutineRequest request, PlaceLinkResolver places) {
    setIfPresent(request.name(), routine::setName);
    setIfPresent(request.description(), routine::setDescription);
    if (request.placeId() != null) {
      routine.setPlaceId(places.resolve(routine.getOwnerId(), request.placeId()));
    }
    setIfPresent(request.archived(), routine::setArchived);
    setIfPresent(request.clientUpdatedAt(), routine::setClientUpdatedAt);
  }

  private static <T> void setIfPresent(T value, Consumer<T> setter) {
    if (value != null) {
      setter.accept(value);
    }
  }

  /**
   * Builds the row a create payload describes and writes it, returning <b>what the flush
   * produced</b> — the version Hibernate assigns during it is the value the client's next {@code
   * If-Match} must carry.
   *
   * <p>The primary key decides a re-used id, rather than a {@code SELECT} first: two concurrent
   * creates would both pass a check-then-act and one of them would still meet the key. Only that
   * key is translated. Any other constraint keeps its own exception and the advice's wording,
   * because answering "a routine with that id already exists" to a broken foreign key is a lie that
   * reads like a diagnosis.
   *
   * <p>The repository arrives as a <b>parameter</b> rather than as a field of an injected
   * component, which is what keeps this method exercisable: {@code RoutineServiceCreateTest} mocks
   * the repository and drives the whole translation through it, and a collaborator holding the
   * repository would be mocked there instead and enforce nothing.
   */
  static Routine insert(
      RoutineRepository routineRepository,
      UUID userId,
      CreateRoutineRequest request,
      PlaceLinkResolver places,
      UUID mutationId) {
    try {
      Routine row = routineRepository.saveAndFlush(unsaved(userId, request, places));
      if (request.clientUpdatedAt() != null) {
        routineRepository.recordClientStamp(row, null, mutationId);
      }
      return row;
    } catch (DataIntegrityViolationException e) {
      if (e.getCause() instanceof ConstraintViolationException violation
          && ROUTINES_PRIMARY_KEY.equals(violation.getConstraintName())) {
        throw new DuplicateResourceException("A routine with that id already exists");
      }
      throw e;
    }
  }

  /**
   * The row a create payload describes, not written; {@code insert} saves it and a dry run maps it.
   */
  static Routine unsaved(UUID userId, CreateRoutineRequest request, PlaceLinkResolver places) {
    Routine routine = new Routine();
    routine.setId(request.id());
    routine.setOwnerId(userId);
    routine.setName(request.name());
    routine.setDescription(request.description());
    routine.setPlaceId(places.resolve(userId, request.placeId()));
    routine.setArchived(false);
    routine.setClientUpdatedAt(request.clientUpdatedAt());
    return routine;
  }

  /**
   * Derives a copy of an existing row — unwritten, but runs one ownership query for the place; the
   * caller flushes it. {@code id} is minted here, since the client names none for a duplicate.
   * {@code originRoutineId} becomes the source's own id, {@code archived} is forced to {@code
   * false} whatever the source carried, and {@code clientUpdatedAt} is left null — a duplicate is a
   * server-side event, not a client mutation, so there is no client instant to store.
   *
   * <p><b>No primary-key translation here, unlike {@link #insert}.</b> That translation exists
   * because a <em>client</em> names the id on create, so a collision is a real, client-visible
   * outcome worth a 409 for. Here the id comes from {@link UuidV7#generate()} and the instance is
   * freshly built, so {@link com.reprise.common.entity.BaseEntity#isNew()} is {@code true} and
   * Spring Data always routes the save through {@code persist} — there is no preceding {@code
   * SELECT} for two concurrent duplicates to race, and no check-then-act for a collision to land in
   * the gap of. A caught constraint violation here would in any case name an id the client never
   * sent — "a routine with that id already exists" would be a diagnosis of nothing the caller did.
   */
  static Routine copyOf(UUID ownerId, Routine source, PlaceLinkResolver places) {
    Routine copy = new Routine();
    copy.setId(UuidV7.generate());
    copy.setOwnerId(ownerId);
    copy.setName(copyName(source.getName()));
    copy.setDescription(source.getDescription());
    copy.setPlaceId(places.resolve(ownerId, source.getPlaceId()));
    copy.setArchived(false);
    copy.setOriginRoutineId(source.getId());
    copy.setClientUpdatedAt(null);
    return copy;
  }

  /**
   * The source name, truncated first and suffixed second — never the other order. Measured: with a
   * 120-character source name, appending {@code " (copy)"} first and then truncating the
   * 127-character result back to 120 removes the suffix entirely rather than shortening the name,
   * because the cut lands inside the suffix and everything past it — the whole 7 characters — is
   * dropped; {@code RoutineDuplicateTest}'s 120-character boundary test then fails on {@code
   * endsWith(" (copy)")}. Truncating the name to 113 first reserves those 7 characters so the
   * suffix always survives whole.
   */
  private static String copyName(String name) {
    String truncated =
        name.length() > TRUNCATED_NAME_LENGTH ? name.substring(0, TRUNCATED_NAME_LENGTH) : name;
    return truncated + COPY_SUFFIX;
  }
}
