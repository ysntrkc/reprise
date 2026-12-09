package com.reprise.routine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.NamePosition;
import com.reprise.routine.dto.response.RoutineSummaryResponse;

/**
 * One page of a caller's routines, and the child counts it carries.
 *
 * <p>Separate from {@link RoutineService} for the reason {@link RoutineFieldWriter} and {@link
 * RoutineExerciseReconciler} are: one class cannot also carry the whole read side and stay inside
 * the 300-line limit Checkstyle enforces. Unlike those two, nothing here is a rule a write path
 * enforces — it is the query, the cursor and the count a page is built from, and {@code list} is
 * the entirety of what {@code RoutineService.list} used to do.
 *
 * <p><b>The methods are {@code static}, and the repositories and mapper arrive as parameters</b>,
 * for the same reason {@link RoutineFieldWriter#insert} takes its repository as a parameter rather
 * than as a field of an injected component: it is what keeps {@code RoutineService}'s own
 * constructor unchanged, so extracting this class touches no test file that builds a {@code
 * RoutineService} by hand.
 */
final class RoutinePageReader {

  private RoutinePageReader() {}

  /**
   * One page of the caller's routines.
   *
   * <p><b>The page is cut from the entities and mapped afterwards</b>, as in {@code
   * ExerciseCatalogService.search}: the cursor's sort key is a column of the entity, and building
   * the page from responses would leave the encoder looking the entity back up for every row it
   * emits. Here it would not even be possible — a summary carries no sort key the query orders by.
   *
   * <p>The children of the whole page are counted in one query, after the over-fetched row has been
   * dropped. Counting per routine would be an N+1 over the page; counting before the cut would ask
   * about a row the client never sees.
   */
  static CursorPage<RoutineSummaryResponse> list(
      RoutineRepository routineRepository,
      RoutineExerciseRepository routineExerciseRepository,
      RoutineMapper routineMapper,
      UUID userId,
      RoutineSearchCriteria criteria) {
    int limit = new CursorRequest(criteria.cursor(), criteria.limit()).limit();
    CursorPage<Routine> page =
        CursorPage.ofEncoded(
            fetch(routineRepository, userId, criteria, limit + 1),
            limit,
            RoutinePageReader::cursorOf);
    Map<UUID, Integer> counts = liveChildCounts(routineExerciseRepository, page.items());
    return page.map(
        routine -> routineMapper.toSummary(routine, counts.getOrDefault(routine.getId(), 0)));
  }

  private static List<Routine> fetch(
      RoutineRepository routineRepository,
      UUID userId,
      RoutineSearchCriteria criteria,
      int limitPlusOne) {
    NamePosition position =
        criteria.cursor() == null ? null : CursorCodec.decodeName(criteria.cursor());
    return routineRepository.findPage(
        userId,
        criteria.includeArchived(),
        position == null ? null : position.name(),
        position == null ? null : position.id(),
        PageRequest.of(0, limitPlusOne));
  }

  /**
   * The routine's own {@code name}, and never a folded form of it. {@code
   * RoutineRepository.findPage} orders by {@code name}, and the codec transports whatever it is
   * handed without being able to check it, so a cursor built from anything else lands on the wrong
   * side of the boundary between two rows that sort differently under the two forms and silently
   * repeats or skips one. The catalogue encodes {@code getNameNormalized()} for exactly this
   * reason, its own query ordering by {@code name_normalized}: same rule, opposite column.
   */
  private static String cursorOf(Routine routine) {
    return CursorCodec.encode(new NamePosition(routine.getName(), routine.getId()));
  }

  /**
   * How many exercises each routine on the page still has, in one query for all of them. A routine
   * with none is absent from the map rather than holding zero, so every caller reads it through a
   * default.
   *
   * <p>The empty page returns early to save a round trip, and for no stronger reason than that. Not
   * to avoid an empty {@code IN ()}: measured against this repository method, an empty collection
   * emits {@code ... where re1_0.routine_id in (?) and re1_0.deleted_at is null} and returns no
   * rows.
   *
   * <p><b>Spring Data is what makes that statement differ from the {@code 1=0} {@code
   * ExerciseVisibilityService} records — not Hibernate, and not JPQL.</b> Hibernate renders an
   * empty multi-valued binding as {@code 1=0} whichever entry point reaches it. A <em>derived</em>
   * query never reaches it: {@code ParameterMetadataProvider} converts an empty collection to
   * {@code null} first, so what binds is a single NULL. That is harmless for {@code In}, where
   * {@code IN (NULL)} matches nothing and nothing is the right answer — and a trap for the next
   * {@code NotIn} derived query someone writes, because {@code NOT IN (NULL)} matches nothing too,
   * where "not in the empty set" has to match everything.
   */
  private static Map<UUID, Integer> liveChildCounts(
      RoutineExerciseRepository routineExerciseRepository, List<Routine> page) {
    if (page.isEmpty()) {
      return Map.of();
    }
    Map<UUID, Integer> counts = new HashMap<>();
    for (RoutineExercise child :
        routineExerciseRepository.findByRoutineIdInAndDeletedAtIsNull(
            page.stream().map(Routine::getId).toList())) {
      counts.merge(child.getRoutineId(), 1, Integer::sum);
    }
    return counts;
  }
}
