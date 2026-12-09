package com.reprise.exercise;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Package-private: nothing outside this feature reads exercises directly yet. */
interface ExerciseRepository extends JpaRepository<Exercise, UUID> {

  /**
   * The same page, for a caller holding the query as the user typed it. <b>Prefer this
   * overload.</b>
   *
   * <p>{@code q} and {@code qLike} are two parameters that have to agree: the first must be folded
   * by {@link NameNormalizer}, because that is what produced every stored {@code name_normalized},
   * and the second must be {@link ExerciseSearchCriteria#toLikePattern} applied to <em>that folded
   * value</em> and not to the raw one. A call site that gets either wrong compiles, runs, and
   * returns the wrong rows without an error — the same silent failure the normaliser exists to
   * prevent. So the derivation lives here, once, rather than in every caller.
   *
   * <p>A query that folds to nothing — a space, or the non-breaking space a paste from a web page
   * carries — is dropped rather than refused. {@code normalize} throws on it, being written for
   * names, and a name that folds to nothing is a bad name; a <em>search</em> that folds to nothing
   * is just a search box someone has cleared, and a 400 is a worse answer than the unfiltered list.
   */
  default List<Exercise> search(
      UUID userId,
      boolean ownedOnly,
      String rawQuery,
      String equipment,
      String muscle,
      String category,
      String level,
      String cursorName,
      UUID cursorId,
      int limitPlusOne) {
    String q = normalizedOrNull(rawQuery);
    return search(
        userId,
        ownedOnly,
        q,
        q == null ? null : ExerciseSearchCriteria.toLikePattern(q),
        equipment,
        muscle,
        category,
        level,
        cursorName,
        cursorId,
        limitPlusOne);
  }

  /**
   * Caught rather than pre-checked: {@code String.isBlank} would not catch the non-breaking space,
   * which is not whitespace by Java's definition but is collapsed away by the normaliser's {@code
   * (?U)\s+}. Any second opinion about what folds to nothing is a second derivation point, which is
   * the defect this method exists to remove.
   */
  private static String normalizedOrNull(String rawQuery) {
    if (rawQuery == null) {
      return null;
    }
    try {
      return NameNormalizer.normalize(rawQuery);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  /**
   * One page of the catalogue plus the caller's own exercises, ordered by name.
   *
   * <p><b>Matching is deliberately two predicates.</b> {@code LIKE '%…%'} catches a fragment inside
   * a word, which trigram matching cannot: {@code word_similarity('abl', 'seated cable rows')} is
   * 0.25 against the 0.6 default threshold, because the query's own word-boundary trigrams find no
   * counterpart mid-word. {@code <%} catches a typo, which no substring match can. The {@code
   * gin_trgm_ops} index serves both, so neither is a sequential scan.
   *
   * <p>Word <i>prefixes</i> are the case where the two overlap rather than complement — {@code
   * word_similarity('ro', 'seated cable rows')} is 0.667 and matches on its own, because a query is
   * padded with the same leading trigrams a word start carries. Neither half is redundant for it;
   * they simply agree.
   *
   * <p><b>{@code <%} and not {@code similarity()}.</b> {@code similarity} normalises over both
   * whole strings, so a short query against a longer name is diluted by every character it does not
   * cover: {@code similarity('bennch', 'incline bench press')} is 0.2273, under pg_trgm's 0.3
   * default, while {@code word_similarity} of the same pair — which {@code <%} is the operator form
   * of, and which scores the query against the best-matching substring — is 0.6250, over its own
   * 0.6. That pair is the fixture behind {@code
   * ExerciseSearchIT.should_findAnExercise_when_theQueryIsMistyped}, so substituting the
   * whole-string function reds the suite rather than quietly narrowing what search can find. The
   * query goes on the left.
   *
   * <p><b>What 0.6 buys and what it does not.</b> The threshold is pg_trgm's default and this query
   * does not change it, which is a deliberate limit on typo tolerance rather than an oversight: a
   * dropped or doubled letter is forgiven ({@code 'barbel'} against {@code 'barbell squat'} scores
   * 0.857, {@code 'squatt'} 0.714), but a transposition inside a short word is not ({@code 'cabel'}
   * against {@code 'seated cable rows'} scores 0.5 and finds nothing). Same typo in a longer query
   * has more context to carry it — {@code 'seated cabel rows'} scores 0.714. Lowering the threshold
   * needs a session {@code SET}, which is a connection-pool concern and a product decision about
   * false positives, so it stays out of the query.
   *
   * <p>Ordering is {@code (name_normalized, id)} in every case, including when a query is present.
   * Relevance ordering would need the score in the cursor, and a float in a keyset predicate skips
   * or repeats rows when the encoded and recomputed values disagree in the last bit.
   *
   * <p><b>{@code cursorName} is that same {@code name_normalized} and never the display name.</b>
   * The comparison and the {@code ORDER BY} have to read one value or a page boundary silently
   * moves; the codec transports whatever it is handed and cannot check it, so the check is here and
   * in {@code
   * ExerciseSearchIT.should_resumeFromTheNormalisedName_when_theDisplayNameDiffersFromIt}.
   */
  @Query(
      value =
          """
          SELECT * FROM exercises e
          WHERE e.deleted_at IS NULL
            AND (e.owner_id IS NULL OR e.owner_id = :userId)
            AND (:ownedOnly = FALSE OR e.owner_id = :userId)
            AND (CAST(:q AS text) IS NULL
                 OR e.name_normalized LIKE CAST(:qLike AS text) ESCAPE '!'
                 OR CAST(:q AS text) <% e.name_normalized)
            AND (CAST(:equipment AS text) IS NULL OR e.equipment = CAST(:equipment AS text))
            AND (CAST(:muscle AS text) IS NULL
                 OR e.primary_muscles @> ARRAY[CAST(:muscle AS text)])
            AND (CAST(:category AS text) IS NULL OR e.category = CAST(:category AS text))
            AND (CAST(:level AS text) IS NULL OR e.level = CAST(:level AS text))
            AND (CAST(:cursorName AS text) IS NULL
                 OR (e.name_normalized, e.id) > (CAST(:cursorName AS text), CAST(:cursorId AS uuid)))
          ORDER BY e.name_normalized, e.id
          LIMIT :limitPlusOne
          """,
      nativeQuery = true)
  List<Exercise> search(
      @Param("userId") UUID userId,
      @Param("ownedOnly") boolean ownedOnly,
      @Param("q") String q,
      @Param("qLike") String qLike,
      @Param("equipment") String equipment,
      @Param("muscle") String muscle,
      @Param("category") String category,
      @Param("level") String level,
      @Param("cursorName") String cursorName,
      @Param("cursorId") UUID cursorId,
      @Param("limitPlusOne") int limitPlusOne);

  /**
   * The JPQL half of the visibility rule — a global catalogue row or the caller's own — as one
   * compile-time constant, referenced by {@link #findVisibleIds} and by {@code
   * ExerciseSyncFeedRepository}'s two feed queries rather than retyped in each. Declared here, on
   * the interface {@code ExerciseCatalogService} already treats as the rule's home.
   *
   * <p><b>{@link #search} cannot reference this.</b> That query is {@code nativeQuery = true} —
   * plain SQL, column names ({@code owner_id}) rather than entity fields ({@code ownerId}) — so its
   * own {@code (e.owner_id IS NULL OR e.owner_id = :userId)} stays a second, dialect-forced copy.
   */
  String VISIBLE_TO_USER = "(e.ownerId IS NULL OR e.ownerId = :userId)";

  /**
   * Of these ids, the ones {@code userId} may reference — the rule {@code ExerciseCatalogService}
   * applies to a single row, asked of a whole list at once. Backs {@link ExerciseVisibility}, which
   * is how {@code routine_exercises} and later {@code session_exercises} reach it without this
   * repository leaving the package.
   *
   * <p>The three predicates are the whole rule and each carries weight: {@code IN :ids} answers
   * existence, {@code deletedAt IS NULL} excludes a tombstone whose name is no longer the caller's
   * to show, and the owner clause is what stops one user referencing another's private exercise —
   * {@code fk_routine_exercises_exercise} permits any row in this table, so nothing below this
   * enforces it. {@code RoutineExerciseVisibilityIT} fails if either of the last two is removed.
   *
   * <p>Ids are never returned for rows the caller cannot see, so a missing id and a forbidden one
   * are indistinguishable to the caller. That is deliberate: the alternative confirms that a
   * stranger's exercise exists.
   */
  @Query(
      """
      SELECT e.id FROM Exercise e
      WHERE e.id IN :ids
        AND e.deletedAt IS NULL
        AND """
          + VISIBLE_TO_USER)
  Set<UUID> findVisibleIds(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);

  /**
   * The catalogue rows a chunk of the feed may already hold. One query for the whole chunk rather
   * than one per row: the real feed is around 870 entries, and a lookup each would be 870 round
   * trips.
   *
   * <p>Tombstones are included so returning entries are undeleted.
   *
   * <p>Owner and source scope prevent cross-feed and user-row updates.
   */
  List<Exercise> findByOwnerIdIsNullAndSourceAndExternalIdIn(
      ExerciseSource source, Collection<String> externalIds);

  /**
   * Live ids for one source only. A source-blind retirement pass would tombstone rows held by a
   * different feed; null ids cannot match any feed entry and are excluded.
   */
  @Query(
      "SELECT e.externalId FROM Exercise e "
          + "WHERE e.ownerId IS NULL AND e.source = :source AND e.deletedAt IS NULL AND e.externalId IS NOT NULL")
  List<String> findLiveCatalogueExternalIds(@Param("source") ExerciseSource source);

  /**
   * Live rows for one source; startup seed and the empty-feed guard must not mistake another
   * source's full catalogue for this source's rows.
   */
  long countByOwnerIdIsNullAndSourceAndDeletedAtIsNull(ExerciseSource source);

  /**
   * Tombstones missing rows of this source only: a source-blind pass would retire another feed.
   * References in routines and sessions require tombstones rather than deletes.
   *
   * <p>{@code updated_at} is assigned here by hand because it cannot be assigned anywhere else: a
   * {@code @Modifying} statement is issued straight to the database, so the {@code
   * AuditingEntityListener} that maintains that column never runs and it would otherwise go on
   * describing the last import that touched the row.
   *
   * @implNote The same statement bypasses the persistence context, so a row updated by it keeps
   *     whatever a caller in the same transaction had already loaded. Nothing here re-reads one;
   *     anything that starts to must clear the context or use a new transaction first.
   */
  @Modifying
  @Query(
      """
      UPDATE Exercise e SET e.deletedAt = :at, e.updatedAt = :at
      WHERE e.ownerId IS NULL AND e.source = :source AND e.deletedAt IS NULL
        AND e.externalId IN :externalIds
      """)
  int tombstoneCatalogueRows(
      @Param("source") ExerciseSource source,
      @Param("externalIds") Collection<String> externalIds,
      @Param("at") Instant at);

  /** Live exact normalised names held by another catalogue source, excluding owned rows. */
  @Query(
      "SELECT DISTINCT e.nameNormalized FROM Exercise e WHERE e.ownerId IS NULL"
          + " AND e.deletedAt IS NULL AND e.source <> :source AND e.nameNormalized IN :names")
  Set<String> findLiveCatalogueNamesOfOtherSources(
      @Param("source") ExerciseSource source, @Param("names") Collection<String> names);

  /**
   * The three queries behind the filter menu. Each one reads the global catalogue and nothing else
   * — {@code owner_id IS NULL} — because the answer is cached and shared between callers, so a
   * value taken from one user's own exercise would be offered to every other user. A tombstoned row
   * is excluded for the same reason a search excludes it: the value it contributed is gone.
   *
   * <p>The muscles come from an array column, so the rows are expanded before they are folded; the
   * lateral join names the expanded column, which {@code DISTINCT} and {@code ORDER BY} then both
   * read. {@code ORDER BY} is the reason the menu is stable — {@code DISTINCT} alone may be
   * answered by a hash aggregate, whose output order is arbitrary and would reshuffle the menu
   * between calls.
   */
  @Query(
      value =
          """
          SELECT DISTINCT e.equipment FROM exercises e
          WHERE e.owner_id IS NULL AND e.deleted_at IS NULL AND e.equipment IS NOT NULL
          ORDER BY e.equipment
          """,
      nativeQuery = true)
  List<String> findCatalogueEquipment();

  /**
   * @see #findCatalogueEquipment()
   */
  @Query(
      value =
          """
          SELECT DISTINCT m.muscle FROM exercises e
          CROSS JOIN LATERAL unnest(e.primary_muscles) AS m(muscle)
          WHERE e.owner_id IS NULL AND e.deleted_at IS NULL
          ORDER BY m.muscle
          """,
      nativeQuery = true)
  List<String> findCatalogueMuscles();

  /**
   * @see #findCatalogueEquipment()
   */
  @Query(
      value =
          """
          SELECT DISTINCT e.category FROM exercises e
          WHERE e.owner_id IS NULL AND e.deleted_at IS NULL AND e.category IS NOT NULL
          ORDER BY e.category
          """,
      nativeQuery = true)
  List<String> findCatalogueCategories();
}
