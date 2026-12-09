package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.lang.reflect.Method;
import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import com.reprise.exercise.CatalogImportService;
import com.reprise.exercise.CatalogImportService.Counts;
import com.reprise.exercise.ExerciseFilterService;
import com.reprise.exercise.ExerciseSource;

/**
 * The startup seed. A fresh database and a weekly Sunday cron means an empty catalogue for up to a
 * week, which reads as a broken application rather than as a job that has not run yet.
 *
 * <p>No database and no context: what the seed decides is which of three things to do about a
 * count, and every one of them is observable through {@code CatalogImportService}. The import it
 * delegates to is pinned against real PostgreSQL in {@code CatalogImportJobIT}.
 */
@ExtendWith(MockitoExtension.class)
class CatalogSeedTest {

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

  @Mock private ExerciseCatalogSource source;
  @Mock private ExerciseCatalogSource wgerSource;
  @Mock private CatalogImportService catalogImportService;
  @Mock private ExerciseFilterService exerciseFilterService;
  @Mock private ExerciseImageMirror imageMirror;

  private CatalogImportJob jobSeeding(boolean seedOnStartup) {
    org.mockito.Mockito.lenient().when(source.source()).thenReturn(ExerciseSource.FREE_EXERCISE_DB);
    org.mockito.Mockito.lenient().when(wgerSource.source()).thenReturn(ExerciseSource.WGER);
    return new CatalogImportJob(
        List.of(source, wgerSource),
        catalogImportService,
        exerciseFilterService,
        new CatalogProperties(
            URI.create("https://feed.test/exercises.json"),
            URI.create("https://wger.test/api/v2/exerciseinfo/?limit=2"),
            seedOnStartup),
        imageMirror);
  }

  @Test
  void should_importTheFeed_when_theCatalogueIsEmptyAtStartup() {
    // given: a fresh deployment, whose cron will not fire until Sunday
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(0L);
    given(source.fetch()).willReturn(FEED);
    given(catalogImportService.upsert(ExerciseSource.FREE_EXERCISE_DB, FEED))
        .willReturn(new Counts(1, 0, 0));

    // when
    jobSeeding(true).seedIfEmpty();

    // then: written and not merely fetched — a seed that reads the feed and drops it leaves the
    // catalogue exactly as empty as it found it
    verify(catalogImportService).upsert(ExerciseSource.FREE_EXERCISE_DB, FEED);
  }

  @Test
  void should_importNothing_when_theCatalogueAlreadyHasRows() {
    // given: a restart must not re-import 870 rows for nothing
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(870L);

    // when
    jobSeeding(true).seedIfEmpty();

    // then
    verify(source, never()).fetch();
  }

  @Test
  void should_startAnyway_when_theFeedIsUnreachableAtStartup() {
    // given: a dead container is a worse failure than an empty catalogue
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(0L);
    given(source.fetch()).willThrow(new IllegalStateException("no network"));

    // when / then
    assertThatCode(jobSeeding(true)::seedIfEmpty).doesNotThrowAnyException();
  }

  @Test
  void should_startAnyway_when_theDatabaseWillNotAnswerAtStartup() {
    // given: a blip at boot. The count is the one call the seed makes outside importCatalogue, so
    // sweep's catch has never reached it — only @Async kept it off the thread that publishes the
    // event, and a listener throwing there fails SpringApplication.run outright.
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willThrow(new IllegalStateException("the database is not answering"));

    // when / then
    assertThatCode(jobSeeding(true)::seedIfEmpty).doesNotThrowAnyException();

    // and: nothing is imported on the strength of a count it could not read
    verify(source, never()).fetch();
  }

  @Test
  void should_readNothingAtAll_when_theSeedIsSwitchedOff() {
    // given: the flag application-test.yml sets to false, because an asynchronous import at
    // startup would race every integration test's own fixtures and the failure would look like a
    // flaky query. Nothing is stubbed: a mocked count answers zero of its own accord, so deleting
    // the check below leaves an empty catalogue and an import to go with it.

    // when
    jobSeeding(false).seedIfEmpty();

    // then
    verifyNoInteractions(source, catalogImportService);
  }

  @Test
  void should_seedOnlyTheEmptySource_when_oneCatalogueIsAlreadyFull() {
    // given
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willReturn(870L);
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.WGER)).willReturn(0L);
    given(wgerSource.fetch()).willReturn(FEED);
    given(catalogImportService.upsert(ExerciseSource.WGER, FEED)).willReturn(new Counts(1, 0, 0));

    // when
    jobSeeding(true).seedIfEmpty();

    // then
    verify(catalogImportService).upsert(ExerciseSource.WGER, FEED);
    verify(source, never()).fetch();
  }

  @Test
  void should_seedTheOtherSource_when_oneCountCannotBeRead() {
    // given
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.FREE_EXERCISE_DB))
        .willThrow(new IllegalStateException("db"));
    given(catalogImportService.countLiveCatalogueRows(ExerciseSource.WGER)).willReturn(0L);
    given(wgerSource.fetch()).willReturn(FEED);
    given(catalogImportService.upsert(ExerciseSource.WGER, FEED)).willReturn(new Counts(1, 0, 0));

    // when
    jobSeeding(true).seedIfEmpty();

    // then
    verify(source, never()).fetch();
    verify(catalogImportService).upsert(ExerciseSource.WGER, FEED);
  }

  @Test
  void should_runOnTheApplicationReadyEvent_when_theListenerIsRegistered() throws Exception {
    // given: which event the seed is bound to, and whether it is bound to one at all, is an
    // annotation attribute — nothing about calling seedIfEmpty directly, as every test above
    // does, would notice either changing. An unbound seed is a catalogue that stays empty until
    // Sunday in silence, the same shape of quiet ScheduledJobsIT exists to break.
    Method listener = CatalogImportJob.class.getDeclaredMethod("seedIfEmpty");

    // when
    EventListener annotation = listener.getAnnotation(EventListener.class);

    // then
    assertThat(annotation).isNotNull();
    assertThat(annotation.value()).containsExactly(ApplicationReadyEvent.class);
  }
}
