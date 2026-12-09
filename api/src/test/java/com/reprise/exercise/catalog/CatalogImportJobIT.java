package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseFilterService;
import com.reprise.fixture.CapturedLog;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * The weekly catalogue refresh, against a real PostgreSQL — every rule it enforces is a fact about
 * a row. The unique index on {@code (source, external_id)} ignores {@code deleted_at}, so a
 * returning entry is a collision rather than an insert; the array and {@code jsonb} columns are
 * written by Hibernate rather than by hand; and the tombstone is what a disappearance leaves
 * behind.
 *
 * <p><b>The feed is a bean override and never the network.</b> Specification §2.5 requires that no
 * test of this job reaches GitHub, and {@link ExerciseCatalogSource} is the seam that makes it
 * possible. The stub throws {@link IllegalStateException} rather than a {@code RestClientException}
 * in the failure test, deliberately: the interface declares no failure type, so a job that caught
 * the HTTP client's own exception would defeat the seam and leave this path untested.
 *
 * <p><b>The job is autowired rather than constructed.</b> A {@code new} instance carries no proxy,
 * so {@code @Transactional} added to the job — the regression {@link
 * #should_keepTheEarlierChunks_when_theFeedFailsPartWayThrough()} exists to catch — would be a
 * silent no-op here and the test would pass with the defect in place. It costs an application
 * context of its own, the same price {@code AuthTokenCleanupTransactionBoundaryIT} pays and for the
 * same reason.
 *
 * <p>Deliberately not {@code @Transactional}: several tests import twice and read the table
 * between, which one rolled-back transaction cannot pose.
 */
class CatalogImportJobIT extends AbstractIntegrationTest {

  private static final String SEATED = "Seated_Cable_Rows";
  private static final String SQUAT = "Barbell_Squat";

  /** Must match {@code CatalogImportJob.BATCH}; the chunk test is about that boundary. */
  private static final int BATCH = 500;

  private static final String OWNED_NAME = "My Sled Push";

  @Autowired private CatalogImportJob job;
  @Autowired private ExerciseFilterService exerciseFilterService;
  @Autowired private CacheManager cacheManager;
  @Autowired private JdbcTemplate jdbc;

  @MockitoBean private FreeExerciseDbClient freeExerciseDb;
  @MockitoBean private WgerClient wger;

  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndAdmitOneUser() {
    // CASCADE reaches exercises through fk_exercises_owner, so the catalogue rows go too.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    dropTheCache();
    userId = insertUser();
    given(freeExerciseDb.source()).willReturn(com.reprise.exercise.ExerciseSource.FREE_EXERCISE_DB);
    given(wger.source()).willReturn(com.reprise.exercise.ExerciseSource.WGER);
    given(wger.fetch()).willReturn(List.of());
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    dropTheCache();
    // The chunk test leaves the planner believing this table holds five hundred rows, and those
    // statistics outlive the truncate for every class that shares this database.
    jdbc.execute("ANALYZE exercises");
  }

  /**
   * Emptied through the manager and <b>never</b> through {@link
   * ExerciseFilterService#evictFilters()}, which is the call {@link
   * #should_serveFreshFilterValues_when_theImportFinishes()} exists to prove the job makes.
   * Resetting with it would make the reset and the subject one piece of code: deleting the eviction
   * would delete the reset too, and the test would pass on the stale copy it is meant to catch.
   * That is not hypothetical — {@code ExerciseFiltersIT} was written that way first and its
   * eviction test passed for exactly that reason, failing only when run alone.
   */
  private void dropTheCache() {
    Objects.requireNonNull(cacheManager.getCache(ExerciseFilterService.EXERCISE_FILTERS)).clear();
  }

  @Test
  void should_insertEveryFeedRow_when_theCatalogueIsEmpty() {
    // given
    feedIs(feed(SEATED, SQUAT));

    // when
    int written = job.importCatalogue();

    // then
    assertThat(written).isEqualTo(2);
    assertThat(catalogueNames()).containsExactly("Barbell Squat", "Seated Cable Rows");
  }

  @Test
  void should_copyEveryFieldAcross_when_aRowIsInserted() {
    // given: the array and jsonb columns are the reason this job writes through the entity rather
    // than a hand-written upsert, so a field silently dropped on the way in is the failure this
    // asks about. Every other test here would pass with half of them missing.
    feedIs(feed(SEATED));

    // when
    job.importCatalogue();

    // then
    Map<String, Object> row = catalogueRow(SEATED);
    assertThat(row.get("name")).isEqualTo("Seated Cable Rows");
    assertThat(row.get("name_normalized")).isEqualTo("seated cable rows");
    assertThat(row.get("force")).isEqualTo("pull");
    assertThat(row.get("level")).isEqualTo("beginner");
    assertThat(row.get("mechanic")).isEqualTo("compound");
    assertThat(row.get("equipment")).isEqualTo("cable");
    assertThat(row.get("category")).isEqualTo("strength");
    assertThat(row.get("primary_muscles")).isEqualTo("middle back");
    assertThat(row.get("secondary_muscles")).isEqualTo("biceps|lats");
    assertThat(row.get("image_paths")).isEqualTo(SEATED + "/0.jpg");
    assertThat((String) row.get("instructions")).contains("Sit down on the machine.");
    assertThat(row.get("source")).isEqualTo("FREE_EXERCISE_DB");
    assertThat(row.get("license_code")).isNull();
    assertThat(row.get("license_author")).isNull();
    assertThat(row.get("source_url")).isNull();
    assertThat(row.get("owner_id")).isNull();
    assertThat(row.get("deleted_at")).isNull();
    // Hibernate seeds @Version at zero and writes it explicitly, which is what V9 aligned the
    // column default with. A row that started at one would hand the client a spurious 409.
    assertThat(row.get("version")).isEqualTo(0);
  }

  @Test
  void should_updateRatherThanDuplicate_when_theRowAlreadyExists() {
    // given
    feedIs(feed(SEATED));
    job.importCatalogue();

    // when: the same external id with a changed name
    feedIs(List.of(feedRow(SEATED, "Seated Cable Row")));
    int written = job.importCatalogue();

    // then: one row written, and it is the one that was already there
    assertThat(written).isEqualTo(1);
    assertThat(catalogueNames()).containsExactly("Seated Cable Row");
    assertThat(catalogueRow(SEATED).get("version")).isEqualTo(1);
  }

  @Test
  void should_undeleteARow_when_itReturnsToTheFeed() {
    // given: this is the case the unique index makes a collision rather than an insert —
    // idx_exercises_source_external ignores deleted_at, so an insert here would fail outright
    feedIs(feed(SEATED));
    job.importCatalogue();
    jdbc.update("UPDATE exercises SET deleted_at = now() WHERE external_id = ?", SEATED);

    // when
    feedIs(feed(SEATED));
    job.importCatalogue();

    // then
    assertThat(catalogueNames()).containsExactly("Seated Cable Rows");
    assertThat(catalogueRow(SEATED).get("deleted_at")).isNull();
  }

  @Test
  void should_tombstoneARow_when_itDisappearsFromTheFeed() {
    // given: not deleted — routines and sessions may still reference it
    feedIs(feed(SEATED, SQUAT));
    job.importCatalogue();

    // when
    feedIs(feed(SEATED));
    job.importCatalogue();

    // then
    assertThat(catalogueNames()).containsExactly("Seated Cable Rows");
    Map<String, Object> retired = catalogueRow(SQUAT);
    assertThat(retired.get("deleted_at")).isNotNull();
    // and the audit column moved with it. A @Modifying bulk update bypasses JPA auditing, so
    // updated_at only equals deleted_at because the statement sets it by hand; drop that and it
    // stays at the instant the row was inserted.
    assertThat(retired.get("updated_at")).isEqualTo(retired.get("deleted_at"));
  }

  @Test
  void should_refuseTheImport_when_theFeedRepeatsAnExternalIdAlreadyInTheCatalogue() {
    // given: the steady state — every weekly re-import after the first, where the repeated id is
    // one the catalogue already holds. This is the branch a unique index does not catch: both
    // entries resolve to the same managed row, apply runs twice on it, saveAll writes it once,
    // and the last entry wins by a rule nobody chose. The counts lied about it too, `updated`
    // counting one row twice and `inserted` — derived as chunk.size() - updated — losing one.
    feedIs(feed(SEATED));
    job.importCatalogue();

    // when
    feedIs(List.of(feedRow(SEATED, "Seated Cable Rows"), feedRow(SEATED, "Cable Row")));

    // then: refused, and refused before anything was written, so the row keeps what it had
    assertThatThrownBy(() -> job.importSource(freeExerciseDb))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(catalogueNames()).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_writeNothingAtAll_when_aFeedEntryCarriesNoExternalId() {
    // given: one entry the feed cannot identify. Written, it takes external_id = NULL, and the
    // catalogue then has no way back to it: the chunk lookup can never match it, because
    // IN (…, NULL) is never true in SQL, and findLiveCatalogueExternalIds leaves it out of the
    // retirement pass. It can be inserted and it can never be updated or retired.
    feedIs(List.of(feedRow(SEATED, "Seated Cable Rows"), feedRow(null, "Mystery Lift")));

    // when: two weekly runs through the entry point production actually takes, which swallows the
    // refusal so that a bad feed is not an outage
    job.sweep();
    job.sweep();

    // then: nothing was written by either. This is the assertion that names the defect — left
    // unrefused, the first run leaves two rows, the second three, and every Sunday after that
    // adds one more copy of the entry nobody can name, permanently.
    assertThat(catalogueRowCount()).isZero();
  }

  @Test
  void should_keepServingTheCatalogue_when_theOnlyFeedEntryCarriesNoExternalId() {
    // given: a catalogue imported from a feed that was fine
    feedIs(feed(SEATED, SQUAT));
    job.importCatalogue();

    // when: a feed of exactly one entry, and that entry has no id. The retirement pass is handed
    // a set of size one, so the empty-set guard that exists to refuse a catalogue wipe does not
    // fire — and its only member is null, which equals no live row's external id, so every live
    // row is "missing from the feed".
    feedIs(List.of(feedRow(null, "Mystery Lift")));
    List<String> warnings = logWhile(job::sweep, Level.WARN);

    // then: last week's catalogue is still serving, which is what Requirements §5 promises for a
    // feed the importer cannot use. Unrefused, this single-entry feed tombstones all of it.
    assertThat(catalogueNames()).containsExactly("Barbell Squat", "Seated Cable Rows");

    // and: loudly, naming the entry, because a refusal nobody can see is one nobody can diagnose
    assertThat(warnings).anySatisfy(line -> assertThat(line).contains("Mystery Lift"));
  }

  @Test
  void should_refuseTheImport_when_aRepeatedIdIsSplitAcrossTheChunkBoundary() {
    // given: 501 entries whose first and last share an id, so the pair lands in two different
    // chunks. Both per-chunk checks pass — neither chunk repeats anything — and the first chunk
    // would insert the row while the second quietly updated it, the outcome depending on nothing
    // but where the 500-row boundary happened to fall.
    feedIs(feedRepeatingOneIdAcrossTheChunkBoundary());

    // when / then: caught over the whole feed, before the chunking
    assertThatThrownBy(() -> job.importSource(freeExerciseDb))
        .isInstanceOf(IllegalArgumentException.class);

    // and: refused before the first chunk was written, so there is no half-import to explain
    assertThat(catalogueRowCount()).isZero();
  }

  @Test
  void should_retireNothing_when_theFeedComesBackEmpty() {
    // given: two rows the catalogue is serving
    feedIs(feed(SEATED, SQUAT));
    job.importCatalogue();

    // when: a fetch that succeeded at the HTTP level and returned nothing — a repository
    // restructure, a moved file behind a 200, an empty array from a CDN edge. None of those is
    // upstream saying "retire everything", and zero is the bright line here rather than some
    // percentage: empty is categorically different from small, and a shrink threshold would be a
    // number nobody could justify.
    feedIs(List.of());
    List<String> warnings = logWhile(job::importCatalogue, Level.WARN);

    // then: both still serving. Requirements §5 promises that an import failure leaves the
    // existing catalogue serving, and an import that empties the catalogue and reports success is
    // that same outcome reached by another route. The asymmetry decides it — a wrongly retained
    // row costs a stale entry in a menu, a wrongly tombstoned catalogue costs every routine and
    // session referencing one, and nobody is watching for the manual re-import that recovers it.
    assertThat(catalogueNames()).containsExactly("Barbell Squat", "Seated Cable Rows");

    // and it says so: a refusal nobody can see is a refusal nobody can diagnose, and this one
    // otherwise looks exactly like a week in which upstream changed nothing
    assertThat(warnings)
        .as("the refusal must be visible, and must name what it spared")
        .anySatisfy(
            line ->
                assertThat(line)
                    .contains("Catalogue feed (FREE_EXERCISE_DB) was empty")
                    .contains("2 live catalogue row"));
  }

  @Test
  void should_leaveAUserRowAlone_when_itCarriesAnExternalIdTheFeedAlsoCarries() {
    // given: an owned row with the same upstream key. Source and owner scope must prevent
    // the importer from loading or changing it.
    UUID owned = insertOwnedRow(SEATED);
    feedIs(feed(SEATED));

    // when: the source-scoped index admits a separate catalogue row.
    job.importSource(freeExerciseDb);

    // then: the user's row is exactly as they left it
    Map<String, Object> row = ownedRow(owned);
    assertThat(row.get("name")).isEqualTo(OWNED_NAME);
    assertThat(row.get("source")).isEqualTo("USER");
    assertThat(row.get("version")).isEqualTo(0);
  }

  @Test
  void should_leaveUserRowsAlone_when_importing() {
    // given: a row of the caller's own, which no statement in this job may reach
    UUID owned = insertOwnedRow(null);

    // when
    feedIs(feed(SEATED));
    job.importCatalogue();

    // then: neither tombstoned nor written — any write through the entity would bump @Version
    Map<String, Object> row = ownedRow(owned);
    assertThat(row.get("deleted_at")).isNull();
    assertThat(row.get("name")).isEqualTo(OWNED_NAME);
    assertThat(row.get("version")).isEqualTo(0);
  }

  @Test
  void should_importTheFeed_when_theScheduledEntryPointRuns() {
    // given: sweep() is the only path production ever takes, and every other test in this class
    // drives importCatalogue() directly. Delete the call from sweep's try block and all of them
    // stay green — the failure test passes because nothing was thrown and nothing changed, and
    // ScheduledJobsIT only ever inspects registration. AuthTokenCleanupIT drives its sweep
    // positively for the same reason.
    feedIs(feed(SEATED));

    // when
    job.sweep();

    // then
    assertThat(catalogueNames()).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_stillLogTheCounts_when_theImportChangedNothing() {
    // given: an empty catalogue and a feed carrying nothing, so all four counts are zero. That is
    // the case the line exists for — a cron that stopped firing is otherwise indistinguishable
    // from a cron with nothing to do — and it is the only case where deleting the line costs
    // nothing else that is asserted.
    feedIs(List.of());

    // when
    List<String> logged = logWhile(job::importCatalogue, Level.INFO);

    // then: the four counts stay separate. An import that inserted 870 and one that updated 870
    // are very different events, and one total cannot tell them apart.
    assertThat(logged)
        .contains(
            "Catalogue import (FREE_EXERCISE_DB): 0 inserted, 0 updated, 0 tombstoned, 0 skipped as duplicate");
  }

  @Test
  void should_keepServingTheCatalogue_when_theFeedFails() {
    // given: Requirements §5 promises exactly this — a scheduled method that throws is an outage
    feedIs(feed(SEATED));
    job.importCatalogue();
    given(freeExerciseDb.fetch()).willThrow(new IllegalStateException("upstream down"));

    // when / then: the scheduled entry point must not propagate, and the exception is not the HTTP
    // client's own type — catching RestClientException would defeat the seam and red here
    assertThatCode(job::sweep).doesNotThrowAnyException();
    assertThat(catalogueNames()).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_keepTheEarlierChunks_when_theFeedFailsPartWayThrough() {
    // given: 600 rows, so the 500-row chunk boundary is crossed, with the second chunk poisoned —
    // a name longer than the column. One transaction around the whole import would roll the first
    // chunk back with it, and so would a chunk size wide enough to hold the feed.
    feedIs(sixHundredRecordsWhereTheLastIsInvalid());

    // when
    assertThatThrownBy(() -> job.importSource(freeExerciseDb)).isInstanceOf(RuntimeException.class);

    // then
    assertThat(catalogueRowCount()).isEqualTo(BATCH);
  }

  @Test
  void should_normaliseTheName_when_importing() {
    // given / when
    feedIs(List.of(feedRow("Incline_Bench", "INCLINE Bench Press")));
    job.importCatalogue();

    // then: search folds the query the same way, so a mismatch here silently matches nothing
    assertThat(catalogueRow("Incline_Bench").get("name_normalized"))
        .isEqualTo("incline bench press");
  }

  @Test
  void should_serveFreshFilterValues_when_theImportFinishes() {
    // given: a filter menu cached while the catalogue was empty. The cache was reset in
    // @BeforeEach through the manager, so this holds in a whole-class run and not only alone.
    assertThat(exerciseFilterService.filters().equipment()).isEmpty();
    feedIs(feed(SEATED));

    // when
    job.importCatalogue();

    // then: without the eviction the stale empty menu is served until the hour's expiry, and a
    // catalogue the client cannot filter by is indistinguishable from one that did not import
    assertThat(exerciseFilterService.filters().equipment()).containsExactly("cable");
  }

  @Test
  void should_serveFreshFilterValues_when_aChunkFailsPartWayThrough() {
    // given: a filter menu cached while the catalogue was empty, and the 600-row feed whose last
    // entry is poisoned — so the first chunk commits and the second does not.
    assertThat(exerciseFilterService.filters().equipment()).isEmpty();
    feedIs(sixHundredRecordsWhereTheLastIsInvalid());

    // when: through sweep(), because a half-imported catalogue is what a failed run leaves and
    // sweep is the entry point that survives one
    job.sweep();

    // then: the five hundred rows that did commit are filterable. An eviction the failure skips
    // is the worst case for the cache, not a case it can be excused from: those rows are then
    // invisible to every filter query for the full hour of the TTL, and the menu describes a
    // catalogue that no longer exists.
    assertThat(exerciseFilterService.filters().equipment()).containsExactly("cable");
  }

  @Test
  void should_leaveWgerRowsLive_when_freeExerciseDbIsImported() {
    // given
    feedIs(feed(SEATED));
    wgerIs(wgerEntry("wger-1", "Couch Stretch"));
    job.importCatalogue();

    // when
    job.importSource(freeExerciseDb);

    // then
    assertThat(liveNamesOf("WGER")).containsExactly("Couch Stretch");
  }

  @Test
  void should_leaveFreeExerciseDbRowsLive_when_wgerIsImported() {
    // given
    feedIs(feed(SEATED));
    job.importSource(freeExerciseDb);
    wgerIs(wgerEntry("wger-1", "Couch Stretch"));

    // when
    job.importSource(wger);

    // then
    assertThat(liveNamesOf("FREE_EXERCISE_DB")).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_neverUpdateTheOtherSourcesRow_when_bothShareAnExternalId() {
    // given
    feedIs(feed(SEATED));
    job.importSource(freeExerciseDb);
    wgerIs(wgerEntry(SEATED, "Wall Calf Stretch"));

    // when
    job.importSource(wger);

    // then
    assertThat(catalogueRowOf("FREE_EXERCISE_DB", SEATED).get("name"))
        .isEqualTo("Seated Cable Rows");
    assertThat(catalogueRowOf("WGER", SEATED).get("name")).isEqualTo("Wall Calf Stretch");
  }

  @Test
  void should_retireOnlyItsOwnRow_when_aFeedDropsAnExternalIdTheOtherFeedShares() {
    // given: one external id held by both feeds. The retirement pass reads ids from a
    // source-scoped query, so only this case reaches the tombstone statement with an id the
    // other feed also holds — its own source predicate is what spares the other row.
    feedIs(feed(SEATED, SQUAT));
    job.importSource(freeExerciseDb);
    wgerIs(wgerEntry(SEATED, "Wall Calf Stretch"));
    job.importSource(wger);
    feedIs(feed(SQUAT));

    // when: free-exercise-db drops the shared id
    job.importSource(freeExerciseDb);

    // then
    assertThat(catalogueRowOf("FREE_EXERCISE_DB", SEATED).get("deleted_at")).isNotNull();
    assertThat(catalogueRowOf("WGER", SEATED).get("deleted_at")).isNull();
  }

  @Test
  void should_keepFreeExerciseDbImported_when_theWgerFetchFails() {
    // given
    feedIs(feed(SEATED));
    given(wger.fetch()).willThrow(new IllegalStateException("wger down"));

    // when
    job.sweep();

    // then
    assertThat(liveNamesOf("FREE_EXERCISE_DB")).containsExactly("Seated Cable Rows");
    assertThat(liveNamesOf("WGER")).isEmpty();
  }

  @Test
  void should_leaveWgerRowsInPlace_when_theWgerFetchFailsLater() {
    // given
    wgerIs(wgerEntry("wger-1", "Couch Stretch"));
    job.importSource(wger);
    given(wger.fetch()).willThrow(new IllegalStateException("page 7 answered 500"));

    // when
    job.sweep();

    // then
    assertThat(liveNamesOf("WGER")).containsExactly("Couch Stretch");
  }

  @Test
  void should_retireNothing_when_theWgerFeedIsEmpty() {
    // given
    wgerIs(wgerEntry("wger-1", "Couch Stretch"));
    job.importSource(wger);
    wgerIs();

    // when
    job.importSource(wger);

    // then
    assertThat(liveNamesOf("WGER")).containsExactly("Couch Stretch");
  }

  @Test
  void should_skipANewWgerEntry_when_aFreeExerciseDbRowHasTheSameName() {
    // given
    feedIs(List.of(feedRow(SEATED, "Plank")));
    job.importSource(freeExerciseDb);
    wgerIs(wgerEntry("wger-2", "  PLANK "));

    // when
    job.importSource(wger);

    // then
    assertThat(liveNamesOf("WGER")).isEmpty();
  }

  @Test
  void should_keepAndUpdateAWgerRow_when_itsNameLaterCollides() {
    // given
    wgerIs(wgerEntry("wger-3", "Farmers Carry"));
    job.importSource(wger);
    UUID id = idOf("WGER", "wger-3");
    feedIs(List.of(feedRow(SEATED, "Plank")));
    job.importSource(freeExerciseDb);

    // when: the existing wger id is renamed to an exact name held by free-exercise-db
    wgerIs(wgerEntry("wger-3", "Plank"));
    job.importSource(wger);

    // then
    assertThat(idOf("WGER", "wger-3")).isEqualTo(id);
    assertThat(liveNamesOf("WGER")).containsExactly("Plank");
  }

  @Test
  void should_copyLicenceAndKind_when_aWgerRowIsInserted() {
    // given
    wgerIs(wgerEntry("wger-1", "Couch Stretch"));

    // when
    job.importSource(wger);

    // then
    assertThat(catalogueRowOf("WGER", "wger-1"))
        .containsEntry("license_code", "CC-BY-SA-4.0")
        .containsEntry("license_author", "A")
        .containsEntry("source_url", "https://wger.de/exercise/1/view/")
        .containsEntry("default_kind", "HOLD")
        .containsEntry("equipment", "body only");
  }

  private Map<String, Object> catalogueRowOf(String source, String externalId) {
    return jdbc.queryForMap(
        SELECT_ROW + " WHERE source = ? AND external_id = ?", source, externalId);
  }

  private UUID idOf(String source, String externalId) {
    return jdbc.queryForObject(
        "SELECT id FROM exercises WHERE source = ? AND external_id = ?",
        UUID.class,
        source,
        externalId);
  }

  private void wgerIs(CatalogEntry... entries) {
    given(wger.fetch()).willReturn(List.of(entries));
  }

  private static CatalogEntry wgerEntry(String externalId, String name) {
    return new CatalogEntry(
        externalId,
        name,
        null,
        null,
        null,
        "body only",
        "stretching",
        com.reprise.exercise.ExerciseKind.HOLD,
        List.of(),
        List.of(),
        null,
        List.of(),
        "CC-BY-SA-4.0",
        "A",
        "https://wger.de/exercise/1/view/");
  }

  private List<String> liveNamesOf(String source) {
    return jdbc.queryForList(
        "SELECT name FROM exercises WHERE source = ? AND deleted_at IS NULL", String.class, source);
  }

  // --- fixtures -------------------------------------------------------------------------------

  private void feedIs(List<CatalogRecord> records) {
    given(freeExerciseDb.fetch())
        .willReturn(records.stream().map(FreeExerciseDbClient::toEntry).toList());
  }

  /**
   * Everything <em>any</em> logger emitted at {@code level} while {@code body} ran, not only this
   * job's: {@link CapturedLog} appends to the root logger and the filter below has no logger-name
   * predicate.
   *
   * <p>This job's logger is raised because {@code application-test.yml} pins {@code com.reprise} at
   * WARN, so its INFO line is otherwise never emitted during the suite.
   */
  private static List<String> logWhile(Runnable body, Level level) {
    try (CapturedLog log = CapturedLog.raisingToDebug(CatalogImportJob.class.getName())) {
      body.run();
      return log.events().stream()
          .filter(event -> event.getLevel() == level)
          .map(ILoggingEvent::getFormattedMessage)
          .toList();
    }
  }

  /** The feed's own naming: an entry's id is its display name with underscores for spaces. */
  private static List<CatalogRecord> feed(String... externalIds) {
    return Arrays.stream(externalIds).map(id -> feedRow(id, id.replace('_', ' '))).toList();
  }

  private static CatalogRecord feedRow(String externalId, String name) {
    return new CatalogRecord(
        externalId,
        name,
        "pull",
        "beginner",
        "compound",
        "cable",
        "strength",
        List.of("middle back"),
        List.of("biceps", "lats"),
        List.of("Sit down on the machine.", "Pull the handle to your torso."),
        List.of(externalId + "/0.jpg"));
  }

  /** {@code BATCH + 1} entries whose first and last share an id, one on each side of the split. */
  private static List<CatalogRecord> feedRepeatingOneIdAcrossTheChunkBoundary() {
    List<CatalogRecord> records = new ArrayList<>(BATCH + 1);
    for (int i = 0; i < BATCH; i++) {
      records.add(feedRow("Chunk_Probe_" + i, "Chunk Probe " + i));
    }
    records.add(feedRow("Chunk_Probe_0", "Chunk Probe 0, again"));
    return records;
  }

  /** One row past the chunk boundary, and the last of them carries a name the column refuses. */
  private static List<CatalogRecord> sixHundredRecordsWhereTheLastIsInvalid() {
    List<CatalogRecord> records = new ArrayList<>(BATCH + 100);
    for (int i = 0; i < BATCH + 100; i++) {
      records.add(feedRow("Chunk_Probe_" + i, "Chunk Probe " + i));
    }
    records.set(records.size() - 1, feedRow("Chunk_Probe_last", "x".repeat(200)));
    return records;
  }

  // --- reading the table ----------------------------------------------------------------------

  private List<String> catalogueNames() {
    return jdbc.queryForList(
        "SELECT name FROM exercises WHERE owner_id IS NULL AND deleted_at IS NULL"
            + " ORDER BY name_normalized",
        String.class);
  }

  private int catalogueRowCount() {
    return Objects.requireNonNull(
        jdbc.queryForObject(
            "SELECT count(*) FROM exercises WHERE owner_id IS NULL", Integer.class));
  }

  /**
   * The columns as the database holds them. The three {@code text[]} columns and the {@code jsonb}
   * one are flattened to text here rather than asserted through the entity, because what is being
   * claimed is what the round trip produced and not what the Java object held.
   */
  private Map<String, Object> catalogueRow(String externalId) {
    return jdbc.queryForMap(SELECT_ROW + " WHERE external_id = ?", externalId);
  }

  private Map<String, Object> ownedRow(UUID id) {
    return jdbc.queryForMap(SELECT_ROW + " WHERE id = ?", id);
  }

  private static final String SELECT_ROW =
      """
      SELECT name, name_normalized, force, level, mechanic, equipment, category, source,
             version, deleted_at, updated_at, owner_id, license_code, license_author, source_url, default_kind,
             array_to_string(primary_muscles, '|')   AS primary_muscles,
             array_to_string(secondary_muscles, '|') AS secondary_muscles,
             array_to_string(image_paths, '|')       AS image_paths,
             instructions::text                      AS instructions
        FROM exercises
      """;

  /**
   * @param externalId normally null — no write path sets one on an owned row
   */
  private UUID insertOwnedRow(String externalId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, external_id, name, name_normalized, source, version)"
            + " VALUES (?, ?, ?, ?, ?, 'USER', 0)",
        id,
        userId,
        externalId,
        OWNED_NAME,
        "my sled push");
    return id;
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        "catalog-import@example.com",
        "$2a$12$notarealhash",
        "Catalogue Import Probe");
    return id;
  }
}
