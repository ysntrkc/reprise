package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exercise.CatalogImportService;
import com.reprise.exercise.CatalogImportService.Counts;
import com.reprise.exercise.ExerciseFilterService;
import com.reprise.exercise.ExerciseSource;

/**
 * Images follow a successful free-exercise-db import and nothing else, and only once the whole pass
 * is done: after the other source and after the filter eviction, so a long download never holds
 * either back. Built the way {@code CatalogSeedTest} builds the job: no context, every collaborator
 * a mock.
 */
@ExtendWith(MockitoExtension.class)
class CatalogImportJobImagesTest {

  private static final List<CatalogEntry> FEED =
      List.of(
          FreeExerciseDbClient.toEntry(
              new CatalogRecord(
                  "Barbell_Squat",
                  "Barbell Squat",
                  "push",
                  "beginner",
                  "compound",
                  "barbell",
                  "strength",
                  List.of("quadriceps"),
                  List.of("glutes"),
                  List.of("Stand with the bar across your shoulders."),
                  List.of("Barbell_Squat/0.jpg"))));

  @Mock private ExerciseCatalogSource freeSource;
  @Mock private ExerciseCatalogSource wgerSource;
  @Mock private CatalogImportService catalogImportService;
  @Mock private ExerciseFilterService exerciseFilterService;
  @Mock private ExerciseImageMirror imageMirror;

  private CatalogImportJob job(ExerciseCatalogSource... sources) {
    return job(false, sources);
  }

  private CatalogImportJob job(boolean seedOnStartup, ExerciseCatalogSource... sources) {
    lenient().when(freeSource.source()).thenReturn(ExerciseSource.FREE_EXERCISE_DB);
    lenient().when(wgerSource.source()).thenReturn(ExerciseSource.WGER);
    return new CatalogImportJob(
        List.of(sources),
        catalogImportService,
        exerciseFilterService,
        new CatalogProperties(
            URI.create("https://feed.test/exercises.json"),
            URI.create("https://wger.test/api/v2/exerciseinfo/?limit=2"),
            seedOnStartup),
        imageMirror);
  }

  private void givenUpsertsOne(ExerciseSource source) {
    given(catalogImportService.upsert(source, FEED)).willReturn(new Counts(1, 0, 0));
  }

  @Test
  void should_refreshImages_when_freeExerciseDbImportSucceeds() {
    // given
    given(freeSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.FREE_EXERCISE_DB);

    // when
    job(freeSource).importCatalogue();

    // then
    verify(imageMirror).refresh();
  }

  @Test
  void should_notRefreshImages_when_freeExerciseDbImportFails() {
    // given
    given(freeSource.fetch()).willThrow(new IllegalStateException("no network"));

    // when
    job(freeSource).importCatalogue();

    // then
    verify(imageMirror, never()).refresh();
  }

  @Test
  void should_notRefreshImages_when_onlyWgerImports() {
    // given
    given(wgerSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.WGER);

    // when
    job(wgerSource).importCatalogue();

    // then
    verify(imageMirror, never()).refresh();
  }

  @Test
  void should_keepTheImportResult_when_refreshThrows() {
    // given
    given(freeSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.FREE_EXERCISE_DB);
    doThrow(new IllegalStateException("disk gone")).when(imageMirror).refresh();

    // when
    int written = job(freeSource).importCatalogue();

    // then
    assertThat(written).isEqualTo(1);
  }

  @Test
  void should_refreshImagesOnce_when_bothSourcesImport() {
    // given
    given(freeSource.fetch()).willReturn(FEED);
    given(wgerSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.FREE_EXERCISE_DB);
    givenUpsertsOne(ExerciseSource.WGER);

    // when
    job(wgerSource, freeSource).importCatalogue();

    // then: the wger import and the filter eviction both come before the images
    InOrder order = inOrder(catalogImportService, exerciseFilterService, imageMirror);
    order.verify(catalogImportService).upsert(ExerciseSource.WGER, FEED);
    order.verify(exerciseFilterService).evictFilters();
    order.verify(imageMirror).refresh();
    verify(imageMirror, times(1)).refresh();
  }

  @Test
  void should_notRefreshImages_when_onlyWgerSucceeds() {
    // given
    given(freeSource.fetch()).willThrow(new IllegalStateException("no network"));
    given(wgerSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.WGER);

    // when
    job(freeSource, wgerSource).importCatalogue();

    // then
    verify(imageMirror, never()).refresh();
  }

  @Test
  void should_refreshImagesAfterEviction_when_seedingAnEmptyCatalogue() {
    // given
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(0L);
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.WGER)).willReturn(0L);
    given(freeSource.fetch()).willReturn(FEED);
    given(wgerSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.FREE_EXERCISE_DB);
    givenUpsertsOne(ExerciseSource.WGER);

    // when
    job(true, freeSource, wgerSource).seedIfEmpty();

    // then
    InOrder order = inOrder(catalogImportService, exerciseFilterService, imageMirror);
    order.verify(catalogImportService).upsert(ExerciseSource.WGER, FEED);
    order.verify(exerciseFilterService).evictFilters();
    order.verify(imageMirror).refresh();
  }

  @Test
  void should_notRefreshImages_when_theSeedOfFreeExerciseDbFails() {
    // given
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(0L);
    given(freeSource.fetch()).willThrow(new IllegalStateException("no network"));

    // when
    job(true, freeSource).seedIfEmpty();

    // then
    verify(imageMirror, never()).refresh();
  }

  @Test
  void should_notRefreshImages_when_freeExerciseDbAlreadyHasRows() {
    // given: only the empty wger catalogue is seeded
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(870L);
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.WGER)).willReturn(0L);
    given(wgerSource.fetch()).willReturn(FEED);
    givenUpsertsOne(ExerciseSource.WGER);

    // when
    job(true, freeSource, wgerSource).seedIfEmpty();

    // then
    verify(imageMirror, never()).refresh();
  }
}
