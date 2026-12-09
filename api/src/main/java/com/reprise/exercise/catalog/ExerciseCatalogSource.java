package com.reprise.exercise.catalog;

import java.util.List;

import com.reprise.exercise.ExerciseSource;

/**
 * Where the catalogue comes from.
 *
 * <p>The seam exists so the import job depends on an interface rather than on an HTTP client: every
 * test of the job supplies a file-backed implementation and never reaches the network
 * (specification §2.5).
 *
 * <p>Public for the same reason as {@link CatalogRecord}: {@code CatalogImportService}, which the
 * import writes through, lives in {@code com.reprise.exercise}, one package up, and package-private
 * access does not reach across that boundary in either direction.
 */
public interface ExerciseCatalogSource {

  /**
   * The whole catalogue, or a failure.
   *
   * <p><b>The failure type is deliberately unnamed, and a caller must not narrow it.</b> The only
   * exception a reader of this interface could discover is {@code RestClientException}, which
   * belongs to {@link FreeExerciseDbClient}'s own package and is an artefact of how that one
   * implementation happens to fetch. Catching it would tie every caller to that implementation —
   * the seam this interface exists to create would be gone, a file-backed or in-memory source
   * throwing anything else would take the caller down, and the failure path would be untestable
   * without an HTTP client. {@code CatalogImportJob} therefore catches {@code RuntimeException}.
   *
   * <p>Checked exceptions are excluded by the signature rather than by convention: an
   * implementation that reads a file or a socket converts its own {@code IOException} rather than
   * pushing it onto callers who have no more idea what to do with it.
   *
   * @return every entry the source carries, never {@code null} and possibly empty
   * @throws RuntimeException if the catalogue could not be read <em>in full</em>. A partial answer
   *     is a failure, not a short list: a caller cannot tell "upstream dropped these entries" from
   *     "the read stopped early", and the first of those retires rows.
   */
  ExerciseSource source();

  List<CatalogEntry> fetch();
}
