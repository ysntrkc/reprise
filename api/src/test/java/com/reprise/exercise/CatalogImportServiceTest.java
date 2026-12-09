package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.CatalogImportService.Counts;
import com.reprise.exercise.catalog.CatalogEntry;

/**
 * The one thing this service decides for itself rather than delegating: what it refuses.
 *
 * <p>Everything else it does is a fact about a row and is pinned against real PostgreSQL in {@code
 * CatalogImportJobIT}. The precondition below needs no database, and wants a test that cannot
 * depend on one — the whole point of it is that the statement never reaches the database at all.
 */
@ExtendWith(MockitoExtension.class)
class CatalogImportServiceTest {

  @Mock private ExerciseRepository exerciseRepository;

  @Spy private Clock clock = Clock.fixed(Instant.parse("2026-08-13T04:00:00Z"), ZoneOffset.UTC);

  @InjectMocks private CatalogImportService service;

  @BeforeEach
  void noNamesTakenByAnotherSource() {
    lenient()
        .when(exerciseRepository.findLiveCatalogueNamesOfOtherSources(any(), any()))
        .thenReturn(Set.of());
  }

  @Test
  void should_refuseToRetireAnything_when_theSetOfPresentIdsIsEmpty() {
    // given: an empty set names every live catalogue row for retirement. CatalogImportJob already
    // refuses to run the pass for an empty feed, but this method is public on a public class —
    // it has to be, to cross the package boundary — so any future caller in any package could
    // wipe the catalogue by handing it an empty collection.

    // when / then: refused, and loudly. A silent decline would make the method's contract
    // unusable: a caller could not tell "nothing needed retiring" from "I was ignored".
    assertThatThrownBy(() -> service.retireMissing(ExerciseSource.FREE_EXERCISE_DB, Set.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("empty");

    // and: refused before anything was read or written, not after
    verifyNoInteractions(exerciseRepository);
  }

  @Test
  void should_refuseTheWholeChunk_when_twoEntriesShareAnExternalId() {
    // given: a feed describing two exercises under one identity. Left unrefused this behaves two
    // different ways for the same malformed input — a brand-new id has both entries take the
    // insert branch and meets idx_exercises_source_external, while an id already in the table (the
    // steady state, every re-import after the first) resolves both entries to one managed row,
    // applies twice, and lets whichever entry came last silently win.
    List<CatalogEntry> chunk =
        List.of(record("Barbell_Squat", "Barbell Squat"), record("Barbell_Squat", "Back Squat"));

    // when / then: one rule for both branches, and the id is named so an operator can find it
    assertThatThrownBy(() -> service.upsert(ExerciseSource.FREE_EXERCISE_DB, chunk))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Barbell_Squat");

    // and: nothing was read or written on the way to refusing
    verifyNoInteractions(exerciseRepository);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   "})
  void should_refuseTheWholeChunk_when_anEntryCarriesNoExternalId(String missing) {
    // given: external_id is the only key the catalogue has for a feed entry. Written without one
    // the row is unreachable in both directions — findByOwnerIdIsNullAndSourceAndExternalIdIn can
    // never
    // match it, because IN (…, NULL) is never true in SQL, and findLiveCatalogueExternalIds
    // excludes it from the retirement pass — so every weekly import inserts another copy and
    // nothing can ever remove one.
    List<CatalogEntry> chunk =
        List.of(record("Barbell_Squat", "Barbell Squat"), record(missing, "Mystery Lift"));

    // when / then: refused as loudly as a repeated id, and named by the only thing the entry has
    // left to be named by
    assertThatThrownBy(() -> service.upsert(ExerciseSource.FREE_EXERCISE_DB, chunk))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Mystery Lift");

    // and: nothing was read or written on the way to refusing
    verifyNoInteractions(exerciseRepository);
  }

  @Test
  void should_refuseToRetireAnything_when_thePresentIdsCarryANull() {
    // given: a set of one, so the empty-set guard above does not fire — and that one member is
    // null, which no live catalogue row's external id can equal. Every live row is therefore
    // "missing from the feed" and the pass names all of them for retirement: the catalogue wipe
    // the empty-set guard exists to refuse, reached through a set that is not empty.

    // when / then
    assertThatThrownBy(
            () ->
                service.retireMissing(
                    ExerciseSource.FREE_EXERCISE_DB,
                    new HashSet<>(Collections.singletonList(null))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("null or blank");

    // and: refused before anything was read or written, not after
    verifyNoInteractions(exerciseRepository);
  }

  @Test
  void should_countAnUpdateAndAnInsertSeparately_when_theChunkHoldsBothKinds() {
    // given: one id already in the catalogue and two that are not, so the two counts differ.
    // <b>The asymmetry is the point.</b> One of each makes both counts 1, which is also what a
    // call site that passes its two arguments the wrong way round produces — and this is the only
    // test in the suite that tells `inserted` from `updated` at all, so that swap would ship with
    // the whole suite green and the import log would report backwards forever.
    Exercise stored = new Exercise();
    stored.setExternalId("Barbell_Squat");
    // The chunk's own ids rather than any(): a lookup handed something else — the names, an empty
    // list, a stale chunk — would still be answered with `stored` and the mismatch would be
    // invisible here. Strict stubs turn a different argument into a failure instead.
    given(
            exerciseRepository.findByOwnerIdIsNullAndSourceAndExternalIdIn(
                ExerciseSource.FREE_EXERCISE_DB,
                List.of("Barbell_Squat", "Deadlift", "Front_Squat")))
        .willReturn(List.of(stored));

    // when
    Counts counts =
        service.upsert(
            ExerciseSource.FREE_EXERCISE_DB,
            List.of(
                record("Barbell_Squat", "Barbell Squat"),
                record("Deadlift", "Deadlift"),
                record("Front_Squat", "Front Squat")));

    // then: through the accessors, and never by comparing against a second positionally-built
    // Counts. `inserted` is derived as chunk.size() - updated, so a miscount moves both numbers —
    // but an expected record built the same way as the actual one agrees with it however the
    // component names are ordered, so swapping them in the record header would stay invisible
    // here while CatalogImportJob, which reads them by name, logged backwards forever.
    assertThat(counts.inserted()).isEqualTo(2);
    assertThat(counts.updated()).isEqualTo(1);

    // and: three rows really went to the repository, the stored one among them. Without this the
    // counts are a report about a write that need not have happened: delete `rows.add(row)` or
    // the saveAll itself and the two assertions above still hold.
    ArgumentCaptor<List<Exercise>> saved = ArgumentCaptor.captor();
    verify(exerciseRepository).saveAll(saved.capture());
    assertThat(saved.getValue()).hasSize(3).contains(stored);
  }

  @Test
  void should_setDefaultKindFromCategory_when_rowIsInsertedOrUpdated() {
    // given: one unseen stretching row and one row whose category has changed
    Exercise existing = new Exercise();
    existing.setId(UuidV7.generate());
    existing.setExternalId("Running");
    existing.setCategory("strength");
    given(
            exerciseRepository.findByOwnerIdIsNullAndSourceAndExternalIdIn(
                ExerciseSource.FREE_EXERCISE_DB, List.of("Yoga", "Running")))
        .willReturn(List.of(existing));

    // when
    service.upsert(
        ExerciseSource.FREE_EXERCISE_DB,
        List.of(
            record("Yoga", "Standing Forward Fold", "stretching"),
            record("Running", "Run", "cardio")));

    // then
    ArgumentCaptor<List<Exercise>> saved = ArgumentCaptor.captor();
    verify(exerciseRepository).saveAll(saved.capture());
    assertThat(saved.getValue())
        .extracting(Exercise::getDefaultKind)
        .containsExactly(ExerciseKind.HOLD, ExerciseKind.CARDIO);
  }

  @Test
  void should_skipANewRow_when_anotherSourceHasItsNormalisedName() {
    // given
    given(
            exerciseRepository.findLiveCatalogueNamesOfOtherSources(
                ExerciseSource.WGER, List.of("plank")))
        .willReturn(Set.of("plank"));

    // when
    Counts counts = service.upsert(ExerciseSource.WGER, List.of(record("wger-1", "  PLANK ")));

    // then
    assertThat(counts.inserted()).isZero();
    assertThat(counts.updated()).isZero();
    assertThat(counts.skipped()).isEqualTo(1);
    verify(exerciseRepository).saveAll(List.of());
  }

  @Test
  void should_updateAnExistingRow_when_anotherSourceTakesItsNewName() {
    // given
    Exercise stored = new Exercise();
    stored.setExternalId("wger-1");
    given(
            exerciseRepository.findByOwnerIdIsNullAndSourceAndExternalIdIn(
                ExerciseSource.WGER, List.of("wger-1")))
        .willReturn(List.of(stored));
    given(
            exerciseRepository.findLiveCatalogueNamesOfOtherSources(
                ExerciseSource.WGER, List.of("plank")))
        .willReturn(Set.of("plank"));

    // when
    Counts counts = service.upsert(ExerciseSource.WGER, List.of(record("wger-1", "Plank")));

    // then
    assertThat(counts.inserted()).isZero();
    assertThat(counts.updated()).isEqualTo(1);
    assertThat(counts.skipped()).isZero();
    verify(exerciseRepository).saveAll(List.of(stored));
    assertThat(stored.getName()).isEqualTo("Plank");
  }

  @Test
  void should_refuseUserSource_when_askedToImportOrRetire() {
    // given / when / then
    assertThatThrownBy(() -> service.upsert(ExerciseSource.USER, List.of(record("x", "x"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("USER");
    assertThatThrownBy(() -> service.retireMissing(ExerciseSource.USER, Set.of("x")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("USER");
    assertThatThrownBy(() -> service.countLiveCatalogueRows(ExerciseSource.USER))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("USER");
    verifyNoInteractions(exerciseRepository);
  }

  @Test
  void should_dropOnlyNullListMembers_when_importing() {
    // Given: a feed entry whose lists carry null members among valid, repeated ones
    CatalogEntry entry =
        new CatalogEntry(
            "null-members",
            "Custom lift",
            null,
            null,
            null,
            null,
            null,
            ExerciseKind.STRENGTH,
            Arrays.asList("Chest", null, "biceps", "Chest"),
            Arrays.asList(null, "triceps", null),
            Arrays.asList("Grip the bar.", null, "Press."),
            Arrays.asList(null, "X/0.jpg"),
            null,
            null,
            null);

    // When
    service.upsert(ExerciseSource.FREE_EXERCISE_DB, List.of(entry));

    // Then: only the nulls go; order and duplicates stay as the feed sent them
    ArgumentCaptor<List<Exercise>> saved = ArgumentCaptor.captor();
    verify(exerciseRepository).saveAll(saved.capture());
    Exercise row = saved.getValue().getFirst();
    assertThat(row.getPrimaryMuscles()).containsExactly("Chest", "biceps", "Chest");
    assertThat(row.getSecondaryMuscles()).containsExactly("triceps");
    assertThat(row.getInstructions()).containsExactly("Grip the bar.", "Press.");
    assertThat(row.getImagePaths()).containsExactly("X/0.jpg");
  }

  private static CatalogEntry record(String externalId, String name) {
    return record(externalId, name, null);
  }

  private static CatalogEntry record(String externalId, String name, String category) {
    return new CatalogEntry(
        externalId,
        name,
        null,
        null,
        null,
        null,
        category,
        com.reprise.exercise.catalog.CatalogKinds.fromCategory(category),
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
