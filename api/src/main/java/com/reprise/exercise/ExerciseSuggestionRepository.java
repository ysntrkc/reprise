package com.reprise.exercise;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The trigram half of {@code ExerciseRepository.search}, asked the other way round: not "which rows
 * match" but "how well does each one match". No new matching code -- the predicate is the same
 * {@code <%} against the same {@code gin_trgm_ops} index, and the score is {@code
 * word_similarity}'s own return value.
 *
 * <p>{@code word_similarity} and not {@code similarity}: the latter normalises over both whole
 * strings, so {@code similarity('bennch', 'incline bench press')} is 0.2273 and misses under
 * pg_trgm's 0.3 default, while {@code word_similarity} of that pair is 0.6250.
 *
 * <p>Its own interface because {@code ExerciseRepository} is at its 300-line ceiling, the same
 * reason {@code ExerciseNameRepository} exists. Package-private for the same reason both are.
 *
 * <p>The projection is an INTERFACE projection, which Spring Data binds by alias, and the aliases
 * are double-quoted so PostgreSQL does not fold them to lowercase. A record projection here would
 * bind POSITIONALLY and a reordered SELECT list would silently shift every value.
 */
interface ExerciseSuggestionRepository extends Repository<Exercise, UUID> {

  @Query(
      value =
          """
          SELECT e.id AS "exerciseId",
                 e.name AS "name",
                 ROUND(CAST(word_similarity(CAST(:q AS text), e.name_normalized) AS numeric), 4)
                   AS "confidence"
          FROM exercises e
          WHERE e.deleted_at IS NULL
            AND (e.owner_id IS NULL OR e.owner_id = :userId)
            AND CAST(:q AS text) <% e.name_normalized
          ORDER BY word_similarity(CAST(:q AS text), e.name_normalized) DESC,
                   e.name_normalized, e.id
          LIMIT :limit
          """,
      nativeQuery = true)
  List<SuggestionRow> suggest(
      @Param("userId") UUID userId, @Param("q") String q, @Param("limit") int limit);

  /** Bound by alias, not by position. */
  interface SuggestionRow {
    UUID getExerciseId();

    String getName();

    BigDecimal getConfidence();
  }
}
