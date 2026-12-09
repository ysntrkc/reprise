package com.reprise.exercise;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.NamePosition;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.ForbiddenOperationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.exercise.dto.request.CreateExerciseRequest;
import com.reprise.exercise.dto.request.ExerciseFields;
import com.reprise.exercise.dto.request.UpdateExerciseRequest;
import com.reprise.exercise.dto.request.UpdateExerciseRequest.ClearableField;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.exercise.dto.response.ExerciseResponse;

import lombok.RequiredArgsConstructor;

/**
 * Catalogue reads, and the three writes an owner may make to their own exercises.
 *
 * <p>The class is package-private and its methods are public: Spring computes no transaction
 * attribute for a non-public method, so a package-private one would carry {@code @Transactional}
 * annotations that silently do nothing.
 */
@Service
@RequiredArgsConstructor
class ExerciseCatalogService {

  private static final String OWNER_NAME_INDEX = "idx_exercises_owner_name";

  /**
   * Format and control characters. {@code Cf} is the class {@code (?U)\s} does not touch and a
   * reader cannot see; the half of {@code Cc} the fold does not collapse is invisible in the same
   * way, and PostgreSQL cannot store U+0000 in a text column at all.
   *
   * <p><b>This is not every character that renders as nothing, and does not claim to be.</b> U+2800
   * BRAILLE PATTERN BLANK is {@code So} and U+3164 HANGUL FILLER is {@code Lo}; neither is
   * whitespace and neither is caught here, so a name carrying one still folds to a value the index
   * reads as distinct and its owner still ends up with a second exercise nobody can tell from the
   * first. Closing that needs a confusables or skeleton pass over the whole name — a different and
   * much larger piece of work — so the residual is recorded rather than papered over.
   */
  private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\p{Cc}]");

  private final ExerciseRepository exerciseRepository;
  private final ExerciseMapper exerciseMapper;
  private final Clock clock;

  /**
   * One page of the catalogue plus the caller's own exercises.
   *
   * <p><b>The page is cut from the entities and mapped afterwards</b>, rather than mapped first and
   * cut. The cursor's sort key is {@code name_normalized}, which no response carries and none
   * should — it is an internal column. Building the page from responses would leave the encoder
   * looking the entity back up by id for every row it emits, which is a linear scan per page and,
   * worse, a second place where the sort key could be got wrong.
   */
  @Transactional(readOnly = true)
  public CursorPage<ExerciseResponse> search(UUID userId, ExerciseSearchCriteria criteria) {
    int limit = new CursorRequest(criteria.cursor(), criteria.limit()).limit();
    CursorPage<Exercise> page =
        CursorPage.ofEncoded(
            fetch(userId, criteria, limit + 1), limit, ExerciseCatalogService::cursorOf);
    return page.map(exerciseMapper::toResponse);
  }

  @Transactional(readOnly = true)
  public ExerciseDetailResponse get(UUID userId, UUID exerciseId) {
    return exerciseMapper.toDetail(require(userId, exerciseId));
  }

  /**
   * An exercise of the caller's own. The id may come from the client, because a row created offline
   * has to keep the identity it already has on the device that made it; an id already in the table
   * fails as an insert rather than landing on the row that holds it.
   */
  @Transactional
  public ExerciseDetailResponse create(UUID userId, CreateExerciseRequest request) {
    Exercise exercise = new Exercise();
    exercise.setId(request.id() == null ? UuidV7.generate() : request.id());
    exercise.setOwnerId(userId);
    exercise.setSource(ExerciseSource.USER);
    apply(exercise, request);
    return write(exercise);
  }

  @Transactional
  public ExerciseDetailResponse update(
      UUID userId, UUID exerciseId, int ifMatch, UpdateExerciseRequest request) {
    Exercise exercise = requireOwn(userId, exerciseId);
    requireVersion(exercise, ifMatch);
    apply(exercise, request);
    if (request.clearFields() != null) {
      request.clearFields().forEach(field -> clear(exercise, field));
    }
    return write(exercise);
  }

  /**
   * A tombstone, never a removal: a delete made on one device has to propagate to the next, and a
   * row that was really gone would simply be re-inserted by the following sync. History stays
   * readable behind it — BR-01 gives {@code routine_exercises} and {@code session_exercises} a
   * {@code custom_name} beside a nullable {@code exercise_id} — so references do not block it.
   */
  @Transactional
  public void delete(UUID userId, UUID exerciseId, int ifMatch) {
    Exercise exercise = requireOwn(userId, exerciseId);
    requireVersion(exercise, ifMatch);
    exercise.setDeletedAt(clock.instant());
    exerciseRepository.saveAndFlush(exercise);
  }

  /**
   * The query as the user typed it goes straight through: {@code ExerciseRepository.search} folds
   * it and derives the {@code LIKE} pattern from that same folded value. Normalising here would
   * make this the second derivation point, which is the mismatch that returns no rows and reports
   * nothing.
   */
  private List<Exercise> fetch(UUID userId, ExerciseSearchCriteria criteria, int limitPlusOne) {
    NamePosition position =
        criteria.cursor() == null ? null : CursorCodec.decodeName(criteria.cursor());
    return exerciseRepository.search(
        userId,
        criteria.ownedOnly(),
        criteria.q(),
        criteria.equipment(),
        criteria.muscle(),
        criteria.category(),
        criteria.level(),
        position == null ? null : position.name(),
        position == null ? null : position.id(),
        limitPlusOne);
  }

  /**
   * The sort key and never the display name. The query orders by {@code name_normalized} and the
   * codec transports whatever it is handed without being able to check it, so a cursor built from
   * {@code getName()} lands on the wrong side of a boundary between two rows that fold together and
   * silently repeats or skips one.
   */
  private static String cursorOf(Exercise exercise) {
    return CursorCodec.encode(new NamePosition(exercise.getNameNormalized(), exercise.getId()));
  }

  /**
   * A row the caller may see: not tombstoned, and either global or theirs. Another user's row is
   * absent rather than forbidden — 404, so its existence does not leak.
   */
  private Exercise require(UUID userId, UUID exerciseId) {
    return exerciseRepository
        .findById(exerciseId)
        .filter(exercise -> !exercise.isDeleted())
        .filter(exercise -> exercise.getOwnerId() == null || exercise.getOwnerId().equals(userId))
        .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
  }

  /**
   * A row the caller may write. The two refusals differ on purpose: a catalogue row is forbidden
   * (BR-05) because it is globally visible and a 403 leaks nothing, while another user's row is
   * absent, because a 403 there would confirm that it exists.
   */
  private Exercise requireOwn(UUID userId, UUID exerciseId) {
    Exercise exercise = require(userId, exerciseId);
    if (exercise.getOwnerId() == null) {
      throw new ForbiddenOperationException("Catalogue exercises cannot be modified");
    }
    return exercise;
  }

  private static void requireVersion(Exercise exercise, int ifMatch) {
    if (exercise.getVersion() != ifMatch) {
      throw new VersionConflictException("Exercise has changed", exercise.getVersion());
    }
  }

  /**
   * Saves, and maps <b>what the flush produced</b>. The version an update writes is assigned during
   * that flush, so a response mapped before it would carry the version the caller already held and
   * their next {@code If-Match} would come back 409 — a conflict reported to a client that did
   * everything right, with nothing on the wire to explain it.
   *
   * <p>The unique index decides a duplicate name, rather than a {@code SELECT} first: two
   * concurrent creates would both pass a check-then-act and one of them would still meet the index.
   * Only that index is translated. Any other constraint keeps its own exception and the advice's
   * wording, because answering "an exercise with that name already exists" to a broken foreign key
   * or a re-used primary key is a lie that reads like a diagnosis.
   */
  private ExerciseDetailResponse write(Exercise exercise) {
    try {
      return exerciseMapper.toDetail(exerciseRepository.saveAndFlush(exercise));
    } catch (DataIntegrityViolationException e) {
      if (e.getCause() instanceof ConstraintViolationException violation
          && OWNER_NAME_INDEX.equals(violation.getConstraintName())) {
        throw new DuplicateResourceException("An exercise with that name already exists");
      }
      throw e;
    }
  }

  /**
   * Every field the request names and none it leaves out: a patch that blanked an absent field
   * would discard data the client never mentioned. A new name re-derives the search column, which
   * is the only place a write folds anything.
   */
  private static void apply(Exercise exercise, ExerciseFields fields) {
    if (fields.name() != null) {
      exercise.setNameNormalized(normalized(fields.name()));
      exercise.setName(fields.name());
    }
    setIfPresent(fields.force(), exercise::setForce);
    setIfPresent(fields.level(), exercise::setLevel);
    setIfPresent(fields.mechanic(), exercise::setMechanic);
    setIfPresent(fields.equipment(), exercise::setEquipment);
    setIfPresent(fields.category(), exercise::setCategory);
    setIfPresent(fields.primaryMuscles(), exercise::setPrimaryMuscles);
    setIfPresent(fields.secondaryMuscles(), exercise::setSecondaryMuscles);
    setIfPresent(fields.instructions(), exercise::setInstructions);
    setIfPresent(fields.defaultKind(), exercise::setDefaultKind);
  }

  private static void clear(Exercise exercise, ClearableField field) {
    switch (field) {
      case FORCE -> exercise.setForce(null);
      case LEVEL -> exercise.setLevel(null);
      case MECHANIC -> exercise.setMechanic(null);
      case EQUIPMENT -> exercise.setEquipment(null);
      case CATEGORY -> exercise.setCategory(null);
    }
  }

  private static <T> void setIfPresent(T value, Consumer<T> setter) {
    if (value != null) {
      setter.accept(value);
    }
  }

  /**
   * The stored fold, plus the two things the fold cannot say about a name.
   *
   * <p>{@code (?U)\s} collapses every separator and no format character, so {@code "Bench"} and
   * {@code "Press"} joined by a zero-width space render exactly like {@code "Bench Press"} and fold
   * to something else entirely. One owner could hold both, {@code idx_exercises_owner_name} would
   * see two different values, and no reader could tell the two exercises apart. Refused here rather
   * than absorbed into the fold: changing what {@code normalize} removes changes every {@code
   * name_normalized} in the table, the catalogue importer's included, which is a far larger blast
   * radius for the same guarantee.
   *
   * <p>And {@code NameNormalizer} throws on a name that folds to nothing — the non-breaking space a
   * paste carries, which {@code @NotBlank} does not consider blank because {@code String.trim()}
   * stops at U+0020. Left unconverted that throw is a 500 for something the client got wrong.
   */
  private static String normalized(String name) {
    if (INVISIBLE.matcher(name).find()) {
      // "control or invisible" rather than "invisible": this also refuses the tab or newline a
      // paste carries, and those are characters the user typed with a key they can see.
      throw new InvalidRequestException("name must not contain control or invisible characters");
    }
    try {
      return NameNormalizer.normalize(name);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("name must not be blank");
    }
  }
}
