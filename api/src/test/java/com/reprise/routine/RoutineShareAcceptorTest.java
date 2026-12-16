package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.HexDigest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.OwnShareAcceptanceException;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.exercise.SharedExercise;
import com.reprise.exercise.SharedExercises;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.user.UserRepository;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class RoutineShareAcceptorTest {
  private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
  private static final UUID OWNER = UuidV7.generate();
  private static final UUID RECIPIENT = UuidV7.generate();
  private static final String TOKEN = "A".repeat(41) + "_-";

  @Mock private RoutineShareRepository shares;
  @Mock private RoutineRepository routines;
  @Mock private RoutineExerciseRepository entries;
  @Mock private UserRepository users;
  @Mock private SharedExercises exercises;
  @Mock private RoutineService routineService;
  private RoutineShareAcceptor acceptor;
  private SharedRoutineReader reader;
  private Routine routine;
  private RoutineShare share;

  @BeforeEach
  void setUp() {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    reader = new SharedRoutineReader(shares, routines, entries, users, exercises, clock);
    acceptor = new RoutineShareAcceptor(shares, reader, exercises, routineService, entries, clock);
    routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(OWNER);
    routine.setName("Upper");
    routine.setDescription("Twice weekly");
    routine.setPlaceId(UuidV7.generate());
    share = new RoutineShare();
    share.setId(UuidV7.generate());
    share.setRoutineId(routine.getId());
    share.setSharedByUserId(OWNER);
    share.setSharedWithUserId(RECIPIENT);
    share.setStatus(RoutineShareStatus.PENDING);
    share.setExpiresAt(NOW.plusSeconds(60));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "short",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA!"
      })
  void should_refuseBeforeLookup_when_tokenMalformed(String token) {
    assertThatThrownBy(() -> acceptor.acceptByToken(RECIPIENT, token))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(shares, routines, entries, users, exercises);
  }

  @Test
  void should_keepPerSetRepsAndClearAllWeights_when_acceptingShare() {
    emailLookup();
    JsonMapper json =
        JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    RoutineExercise source =
        json.readValue(
            """
        {"customName":"Press","kind":"STRENGTH","orderIndex":0,"targetSets":3,
         "targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}
        """,
            RoutineExercise.class);
    source.setId(UuidV7.generate());
    ready(List.of(source), Map.of());
    acceptor.acceptById(RECIPIENT, share.getId());
    JsonNode copy = json.valueToTree(createdRequest().exercises().getFirst());
    assertThat(copy.path("targetSetReps")).isEqualTo(json.readTree("[\"12\",\"10\",\"8\"]"));
    assertThat(copy.hasNonNull("targetWeightKg")).isFalse();
    assertThat(copy.hasNonNull("targetSetWeightsKg")).isFalse();
  }

  @Test
  void should_createCopyWithNullPlaceAndWeights_when_accepting() {
    // Given
    emailLookup();
    UUID catalogueId = UuidV7.generate();
    UUID customId = UuidV7.generate();
    UUID adoptedId = UuidV7.generate();
    RoutineExercise first = entry(catalogueId, null, 2);
    RoutineExercise second = entry(customId, "My press", 5);
    RoutineExercise third = entry(null, "Carry", 8);
    SharedExercise catalogue = described(catalogueId, true, true);
    SharedExercise custom = described(customId, false, true);
    ready(List.of(first, second, third), Map.of(catalogueId, catalogue, customId, custom));
    when(exercises.adopt(RECIPIENT, catalogue)).thenReturn(Optional.of(catalogueId));
    when(exercises.adopt(RECIPIENT, custom)).thenReturn(Optional.of(adoptedId));

    // When
    var accepted = acceptor.acceptById(RECIPIENT, share.getId());

    // Then
    CreateRoutineRequest request = createdRequest();
    assertThat(accepted.routineId()).isEqualTo(request.id());
    assertThat(request.id()).isNotEqualTo(routine.getId());
    assertThat(request.id().version()).isEqualTo(7);
    assertThat(request.name()).isEqualTo(routine.getName());
    assertThat(request.description()).isEqualTo(routine.getDescription());
    assertThat(request.placeId()).isNull();
    assertThat(request.clientUpdatedAt()).isNull();
    assertThat(request.exercises()).hasSize(3);
    List<RoutineExercise> sources = List.of(first, second, third);
    for (int i = 0; i < sources.size(); i++) {
      RoutineExercise source = sources.get(i);
      RoutineExerciseFields copy = request.exercises().get(i);
      assertThat(copy.id()).isNotEqualTo(source.getId());
      assertThat(copy.id().version()).isEqualTo(7);
      assertThat(copy.targetWeightKg()).isNull();
      assertThat(copy.orderIndex()).isEqualTo(source.getOrderIndex());
      assertThat(copy.kind()).isEqualTo(source.getKind());
      assertThat(copy.supersetGroup()).isEqualTo(source.getSupersetGroup());
      assertThat(copy.bodyweight()).isEqualTo(source.isBodyweight());
      assertThat(copy.targetSets()).isEqualTo(source.getTargetSets());
      assertThat(copy.targetReps()).isEqualTo(source.getTargetReps());
      assertThat(copy.targetRestSeconds()).isEqualTo(source.getTargetRestSeconds());
      assertThat(copy.targetDurationSeconds()).isEqualTo(source.getTargetDurationSeconds());
      assertThat(copy.note()).isEqualTo(source.getNote());
    }
    assertThat(request.exercises()).extracting(RoutineExerciseFields::id).doesNotHaveDuplicates();
    assertThat(request.exercises())
        .extracting(RoutineExerciseFields::exerciseId)
        .containsExactly(catalogueId, adoptedId, null);
    assertThat(request.exercises())
        .extracting(RoutineExerciseFields::customName)
        .containsExactly(null, "My press", "Carry");
    verify(exercises).describe(OWNER, List.of(catalogueId, customId));
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.ACCEPTED);
    assertThat(share.getRespondedAt()).isEqualTo(NOW);
  }

  @Test
  void should_refuse_when_sharerAcceptsOwnLink() {
    // Given
    linkLookup(false);
    when(routines.findByIdForUpdate(routine.getId())).thenReturn(Optional.of(routine));
    // When / Then
    assertThatThrownBy(() -> acceptor.acceptByToken(OWNER, TOKEN))
        .isInstanceOf(OwnShareAcceptanceException.class);
    verifyNoInteractions(routineService, entries, exercises);
    assertPending();
  }

  @Test
  void should_refuse_when_emailShareAcceptedByAnotherUser() {
    // Given
    emailLookup();
    // When / Then
    assertThatThrownBy(() -> acceptor.acceptById(OWNER, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routines, routineService, entries, exercises);
    assertPending();
  }

  @ParameterizedTest
  @ValueSource(strings = {"link", "acceptance"})
  void should_refuse_when_acceptingNonEmailShareById(String type) {
    // Given
    emailLookup();
    if (type.equals("link")) share.setShareToken(HexDigest.sha256Hex(TOKEN));
    else share.setLinkShareId(UuidV7.generate());
    // When / Then
    assertThatThrownBy(() -> acceptor.acceptById(RECIPIENT, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routines, routineService, entries, exercises);
  }

  @Test
  void should_markSingleUseLinkAcceptedBySomeone_when_accepted() {
    // Given
    linkLookup(false);
    ready(List.of(), Map.of());
    // When
    acceptor.acceptByToken(RECIPIENT, TOKEN);
    // Then
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.ACCEPTED);
    assertThat(share.getRespondedAt()).isEqualTo(NOW);
    assertThat(share.getSharedWithUserId()).isEqualTo(RECIPIENT);
    verify(shares, never()).save(any());
  }

  @Test
  void should_insertAcceptanceRowAndLeaveLinkPending_when_reusable() {
    // Given
    linkLookup(true);
    ready(List.of(), Map.of());
    // When
    acceptor.acceptByToken(RECIPIENT, TOKEN);
    // Then
    var captured = ArgumentCaptor.forClass(RoutineShare.class);
    verify(shares).save(captured.capture());
    RoutineShare acceptance = captured.getValue();
    assertThat(acceptance.getId()).isNotEqualTo(share.getId());
    assertThat(acceptance.getId().version()).isEqualTo(7);
    assertThat(acceptance.getRoutineId()).isEqualTo(routine.getId());
    assertThat(acceptance.getSharedByUserId()).isEqualTo(OWNER);
    assertThat(acceptance.getSharedWithUserId()).isEqualTo(RECIPIENT);
    assertThat(acceptance.getStatus()).isEqualTo(RoutineShareStatus.ACCEPTED);
    assertThat(acceptance.getRespondedAt()).isEqualTo(NOW);
    assertThat(acceptance.getLinkShareId()).isEqualTo(share.getId());
    assertThat(acceptance.getShareToken()).isNull();
    assertThat(acceptance.getExpiresAt()).isNull();
    assertThat(acceptance.isReusable()).isFalse();
    assertPending();
    assertThat(share.getSharedWithUserId()).isNull();
  }

  @Test
  void should_makeSecondCopy_when_reusableLinkAcceptedTwiceBySameUser() {
    // Given
    linkLookup(true);
    ready(List.of(entry(null, "Carry", 0)), Map.of());
    // When
    var first = acceptor.acceptByToken(RECIPIENT, TOKEN);
    var second = acceptor.acceptByToken(RECIPIENT, TOKEN);
    // Then
    assertThat(second.routineId()).isNotEqualTo(first.routineId());
    var requests = ArgumentCaptor.forClass(CreateRoutineRequest.class);
    verify(routineService, times(2)).create(eq(RECIPIENT), requests.capture(), isNull());
    assertThat(requests.getAllValues().get(1).exercises().getFirst().id())
        .isNotEqualTo(requests.getAllValues().getFirst().exercises().getFirst().id());
    var acceptances = ArgumentCaptor.forClass(RoutineShare.class);
    verify(shares, times(2)).save(acceptances.capture());
    assertThat(acceptances.getAllValues()).extracting(RoutineShare::getId).doesNotHaveDuplicates();
    assertPending();
  }

  @Test
  void should_fallBackToByNameEntry_when_catalogueExerciseNoLongerLive() {
    // Given
    linkLookup(false);
    UUID id = UuidV7.generate();
    SharedExercise stale = described(id, true, false);
    ready(List.of(entry(id, null, 0), entry(id, "Override", 1)), Map.of(id, stale));
    when(exercises.adopt(RECIPIENT, stale)).thenReturn(Optional.empty());
    // When
    acceptor.acceptByToken(RECIPIENT, TOKEN);
    // Then
    var copied = createdRequest().exercises();
    assertThat(copied).extracting(RoutineExerciseFields::exerciseId).containsOnlyNulls();
    assertThat(copied)
        .extracting(RoutineExerciseFields::customName)
        .containsExactly("Press", "Override");
    verify(exercises).describe(OWNER, List.of(id));
  }

  @Test
  void should_refuse_when_tokenUnknown() {
    // Given / When / Then
    assertThatThrownBy(() -> acceptor.acceptByToken(RECIPIENT, TOKEN))
        .isInstanceOf(ShareNotAvailableException.class);
    verify(shares).findByShareTokenForUpdate(HexDigest.sha256Hex(TOKEN));
    verifyNoInteractions(routines, routineService, entries, exercises);
  }

  @Test
  void should_refuse_when_shareIdUnknown() {
    // Given / When / Then
    assertThatThrownBy(() -> acceptor.acceptById(RECIPIENT, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routines, routineService, entries, exercises);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void should_hideShare_when_routineDeleted(boolean link) {
    // Given: the routine was deleted after the share was issued.
    if (link) linkLookup(false);
    else emailLookup();
    routine.setDeletedAt(NOW);
    when(routines.findByIdForUpdate(routine.getId())).thenReturn(Optional.of(routine));
    // When / Then
    assertThatThrownBy(() -> accept(link)).isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routineService, entries, exercises);
    verify(shares, never()).save(any());
    assertPending();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void should_refuse_when_shareExpiresWhileAcquiringLock(boolean link) {
    // Given
    AtomicReference<Instant> current = new AtomicReference<>(NOW);
    Clock clock = mock(Clock.class);
    when(clock.instant()).thenAnswer(invocation -> current.get());
    acceptor = new RoutineShareAcceptor(shares, reader, exercises, routineService, entries, clock);
    if (link) {
      share.setShareToken(HexDigest.sha256Hex(TOKEN));
      when(shares.findByShareTokenForUpdate(share.getShareToken()))
          .thenAnswer(
              invocation -> {
                current.set(share.getExpiresAt());
                return Optional.of(share);
              });
    } else {
      when(shares.findByIdForUpdate(share.getId()))
          .thenAnswer(
              invocation -> {
                current.set(share.getExpiresAt());
                return Optional.of(share);
              });
    }
    // When / Then
    assertThatThrownBy(() -> accept(link)).isInstanceOf(ShareNotAvailableException.class);
    var order = inOrder(shares, clock);
    if (link) order.verify(shares).findByShareTokenForUpdate(share.getShareToken());
    else order.verify(shares).findByIdForUpdate(share.getId());
    order.verify(clock).instant();
    verifyNoInteractions(routines, routineService, entries, exercises);
    assertPending();
  }

  @Test
  void should_leaveSharePending_when_copyCreationFails() {
    // Given
    linkLookup(false);
    when(routines.findByIdForUpdate(routine.getId())).thenReturn(Optional.of(routine));
    when(entries.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId()))
        .thenReturn(List.of());
    when(exercises.describe(OWNER, List.of())).thenReturn(Map.of());
    when(routineService.create(eq(RECIPIENT), any(), isNull()))
        .thenThrow(new IllegalStateException("failed"));
    // When / Then
    assertThatThrownBy(() -> acceptor.acceptByToken(RECIPIENT, TOKEN))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("failed");
    assertPending();
    assertThat(share.getSharedWithUserId()).isNull();
    verify(shares, never()).save(any());
  }

  private Object accept(boolean link) {
    return link
        ? acceptor.acceptByToken(RECIPIENT, TOKEN)
        : acceptor.acceptById(RECIPIENT, share.getId());
  }

  private void emailLookup() {
    when(shares.findByIdForUpdate(share.getId())).thenReturn(Optional.of(share));
  }

  private void linkLookup(boolean reusable) {
    share.setShareToken(HexDigest.sha256Hex(TOKEN));
    share.setSharedWithUserId(null);
    share.setReusable(reusable);
    when(shares.findByShareTokenForUpdate(share.getShareToken())).thenReturn(Optional.of(share));
  }

  private void ready(List<RoutineExercise> rows, Map<UUID, SharedExercise> described) {
    when(routines.findByIdForUpdate(routine.getId())).thenReturn(Optional.of(routine));
    when(entries.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId()))
        .thenReturn(rows);
    when(exercises.describe(eq(OWNER), any())).thenReturn(described);
    when(routineService.create(eq(RECIPIENT), any(), isNull()))
        .thenAnswer(
            invocation -> {
              CreateRoutineRequest request = invocation.getArgument(1);
              return new RoutineDetailResponse(
                  request.id(),
                  request.name(),
                  request.description(),
                  request.placeId(),
                  false,
                  null,
                  0,
                  NOW,
                  List.of(),
                  null);
            });
  }

  private CreateRoutineRequest createdRequest() {
    var captured = ArgumentCaptor.forClass(CreateRoutineRequest.class);
    verify(routineService).create(eq(RECIPIENT), captured.capture(), isNull());
    return captured.getValue();
  }

  private void assertPending() {
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.PENDING);
    assertThat(share.getRespondedAt()).isNull();
  }

  private static RoutineExercise entry(UUID exerciseId, String customName, int orderIndex) {
    RoutineExercise entry = new RoutineExercise();
    entry.setId(UuidV7.generate());
    entry.setExerciseId(exerciseId);
    entry.setCustomName(customName);
    entry.setOrderIndex((short) orderIndex);
    entry.setKind(RoutineExerciseKind.STRENGTH);
    entry.setSupersetGroup(UuidV7.generate());
    entry.setBodyweight(true);
    entry.setTargetSets((short) 3);
    entry.setTargetReps("8–12");
    entry.setTargetRestSeconds((short) 90);
    entry.setTargetDurationSeconds(45);
    entry.setTargetWeightKg(new BigDecimal("100.00"));
    entry.setNote("Slow descent");
    return entry;
  }

  private static SharedExercise described(UUID id, boolean catalogue, boolean live) {
    return new SharedExercise(
        id, catalogue, live, "Press", null, null, List.of(), List.of(), List.of());
  }
}
