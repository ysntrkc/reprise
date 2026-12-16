package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit coverage for the catalogue's side of the change feed — the pull-only analogue of {@code
 * RoutineSyncHandlerTest}. {@code apply} has one behaviour and one test: everything else here is
 * {@code pull}/{@code oldestTombstone}.
 */
class ExerciseSyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID CATALOGUE_ROW = UuidV7.generate();
  private static final UUID CUSTOM_ROW = UuidV7.generate();
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

  private final ExerciseSyncFeedRepository repository = mock(ExerciseSyncFeedRepository.class);
  private final ExerciseMapper mapper = mock(ExerciseMapper.class);
  private final ExerciseSyncHandler handler = new ExerciseSyncHandler(repository, mapper);

  @Test
  void should_declareItsType_when_asked() {
    // given / when / then
    assertThat(handler.type()).isEqualTo(SyncEntityType.EXERCISE);
  }

  @Test
  void should_refuse_when_askedToApplyAMutation() {
    // given: EXERCISE is not pushable, and SyncService refuses before reaching a handler —
    // this is the second line, for a caller that bypassed it
    Mutation upsert =
        new Mutation(
            SyncEntityType.EXERCISE,
            SyncOperation.UPSERT,
            CATALOGUE_ROW,
            1,
            Instant.parse("2026-08-24T00:00:00Z"),
            MAPPER.createObjectNode(),
            null);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert);

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
  }

  @Test
  void should_carryBothCatalogueAndCustomRows_when_pulling() {
    // given: a global catalogue row and this user's own custom exercise
    Exercise catalogueRow = liveRow(CATALOGUE_ROW, null);
    Exercise customRow = liveRow(CUSTOM_ROW, USER);
    when(repository.findChangedForUser(eq(USER), eq(Instant.EPOCH), any(), any()))
        .thenReturn(List.of(catalogueRow, customRow));
    ExerciseDetailResponse catalogueResponse = mock(ExerciseDetailResponse.class);
    ExerciseDetailResponse customResponse = mock(ExerciseDetailResponse.class);
    when(mapper.toDetail(catalogueRow)).thenReturn(catalogueResponse);
    when(mapper.toDetail(customRow)).thenReturn(customResponse);

    // when: pulled
    List<SyncRecord> page = handler.pull(USER, null, 50);

    // then: both present — a client needs the catalogue it searches and the rows it created
    assertThat(page).hasSize(2);
    assertThat(page.get(0).payload()).isEqualTo(catalogueResponse);
    assertThat(page.get(1).payload()).isEqualTo(customResponse);
  }

  @Test
  void should_omitThePayload_when_theRowIsTombstoned() {
    // given: a pulled row carrying a deletedAt
    Exercise row = liveRow(CATALOGUE_ROW, null);
    row.setDeletedAt(Instant.parse("2026-08-24T09:05:00Z"));
    when(repository.findChangedForUser(eq(USER), any(), any(), any())).thenReturn(List.of(row));

    // when
    List<SyncRecord> page = handler.pull(USER, null, 50);

    // then: the client needs only the id to drop its local copy, nothing more
    assertThat(page).singleElement().satisfies(r -> assertThat(r.payload()).isNull());
    verify(mapper, never()).toDetail(any());
  }

  @Test
  void should_returnTheOldestTombstone_when_asked() {
    // given
    Instant oldest = Instant.parse("2026-01-01T00:00:00Z");
    when(repository.findOldestTombstone(USER)).thenReturn(Optional.of(oldest));

    // when
    Optional<Instant> result = handler.oldestTombstone(USER);

    // then
    assertThat(result).contains(oldest);
  }

  @Test
  void should_returnTheLatestChange_when_asked() {
    // given
    Instant newest = Instant.parse("2026-08-24T09:00:00Z");
    when(repository.findLatestChange(USER)).thenReturn(Optional.of(newest));

    // when
    Optional<Instant> result = handler.latestChange(USER);

    // then: the newest updatedAt, which pull() cannot supply — that walk is ascending, so its
    // first row is the oldest one still visible rather than the latest change
    assertThat(result).contains(newest);
  }

  @Test
  void should_returnNothing_when_theUserHasNoRowsAtAll() {
    // given
    when(repository.findLatestChange(USER)).thenReturn(Optional.empty());

    // when / then: null all the way up to latestChangeAt, not an epoch standing in for "never"
    assertThat(handler.latestChange(USER)).isEmpty();
  }

  private static Exercise liveRow(UUID id, UUID ownerId) {
    Exercise row = new Exercise();
    row.setId(id);
    row.setOwnerId(ownerId);
    row.setUpdatedAt(Instant.parse("2026-08-24T09:00:00Z"));
    return row;
  }
}
