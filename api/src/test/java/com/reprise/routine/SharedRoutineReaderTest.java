package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.HexDigest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.exercise.SharedExercise;
import com.reprise.exercise.SharedExercises;
import com.reprise.routine.dto.response.SharePerson;
import com.reprise.routine.dto.response.SharedRoutineEntry;
import com.reprise.routine.dto.response.SharedRoutinePayload;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class SharedRoutineReaderTest {
  private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");
  private static final UUID OWNER = UuidV7.generate();
  private static final UUID RECIPIENT = UuidV7.generate();
  @Mock private RoutineShareRepository shares;
  @Mock private RoutineRepository routines;
  @Mock private RoutineExerciseRepository entries;
  @Mock private UserRepository users;
  @Mock private SharedExercises exercises;
  private SharedRoutineReader reader;
  private RoutineShare share;
  private Routine routine;

  @BeforeEach
  void setUp() {
    reader =
        new SharedRoutineReader(
            shares, routines, entries, users, exercises, Clock.fixed(NOW, ZoneOffset.UTC));
    routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(OWNER);
    routine.setName("Upper");
    routine.setDescription("Twice weekly");
    share = new RoutineShare();
    share.setId(UuidV7.generate());
    share.setRoutineId(routine.getId());
    share.setSharedByUserId(OWNER);
    share.setSharedWithUserId(RECIPIENT);
    share.setStatus(RoutineShareStatus.PENDING);
    share.setExpiresAt(NOW.plusSeconds(1));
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
    assertThatThrownBy(() -> reader.previewByToken(token))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(shares, routines, entries, users, exercises);
  }

  @Test
  void should_previewPerSetRepsWithoutAnyWeights() {
    JsonMapper json =
        JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    RoutineExercise source =
        json.readValue(
            """
        {"customName":"Press","kind":"STRENGTH","orderIndex":0,"targetSets":3,
         "targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}
        """,
            RoutineExercise.class);
    stubPayload(List.of(source), Map.of());
    JsonNode preview = json.valueToTree(reader.payload(share, routine).exercises().getFirst());
    assertThat(preview.path("targetSetReps")).isEqualTo(json.readTree("[\"12\",\"10\",\"8\"]"));
    assertThat(preview.has("targetSetWeightsKg")).isFalse();
    assertThat(preview.has("targetWeightKg")).isFalse();
  }

  @Test
  void should_refuse_when_expiresAtEqualsNow() {
    share.setExpiresAt(NOW);
    assertUnavailable();
    verifyNoInteractions(routines);
  }

  @Test
  void should_refuse_when_expiredBeforeNow() {
    share.setExpiresAt(NOW.minusSeconds(1));
    assertUnavailable();
  }

  @ParameterizedTest
  @EnumSource(
      value = RoutineShareStatus.class,
      names = {"REVOKED", "DECLINED", "ACCEPTED", "EXPIRED"})
  void should_refuse_when_statusIsRevokedDeclinedOrAccepted(RoutineShareStatus status) {
    share.setStatus(status);
    assertUnavailable();
  }

  @Test
  void should_refuse_when_rowIsALinkAcceptance() {
    share.setLinkShareId(UuidV7.generate());
    assertUnavailable();
  }

  @Test
  void should_refuse_when_routineTombstoned() {
    routine.setDeletedAt(NOW);
    when(routines.findById(routine.getId())).thenReturn(Optional.of(routine));
    assertUnavailable();
  }

  @Test
  void should_refuse_when_routineNowOwnedBySomeoneElse() {
    routine.setOwnerId(RECIPIENT);
    when(routines.findById(routine.getId())).thenReturn(Optional.of(routine));
    assertUnavailable();
  }

  @Test
  void should_refuse_when_routineMissing() {
    assertUnavailable();
  }

  @Test
  void should_returnRoutine_when_available() {
    when(routines.findById(routine.getId())).thenReturn(Optional.of(routine));
    assertThat(reader.requireAvailable(share, NOW)).isSameAs(routine);
  }

  @Test
  void should_nameEntriesFromCustomNameThenExercise_when_buildingPayload() {
    UUID id = UuidV7.generate();
    UUID stale = UuidV7.generate();
    RoutineExercise first = entry(id, "My press");
    first.setBodyweight(true);
    first.setSupersetGroup(UuidV7.generate());
    first.setTargetSets((short) 3);
    first.setTargetReps("8–12");
    first.setTargetDurationSeconds(45);
    first.setTargetRestSeconds((short) 90);
    first.setNote("Slow descent");
    stubPayload(
        List.of(
            first,
            entry(id, null),
            entry(null, "Carry"),
            entry(stale, "Old name"),
            entry(stale, null)),
        Map.of(id, described(id, false)));

    SharedRoutinePayload payload = reader.payload(share, routine);

    assertThat(payload.routineName()).isEqualTo("Upper");
    assertThat(payload.description()).isEqualTo("Twice weekly");
    assertThat(payload.sharedBy()).isEqualTo(new SharePerson("Sharer"));
    assertThat(payload.exercises())
        .extracting(SharedRoutineEntry::name)
        .containsExactly("My press", "Press", "Carry", "Old name", "Exercise");
    assertThat(payload.exercises().getFirst())
        .isEqualTo(
            new SharedRoutineEntry(
                "My press",
                RoutineExerciseKind.STRENGTH,
                true,
                first.getSupersetGroup(),
                (short) 3,
                "8–12",
                null,
                45,
                (short) 90,
                "Slow descent",
                true));
    assertThat(payload.exercises())
        .extracting(SharedRoutineEntry::custom)
        .containsExactly(true, true, true, true, true);
    verify(exercises).describe(OWNER, List.of(id, stale));
  }

  @Test
  void should_markCatalogueEntriesNotCustom_when_buildingPayload() {
    UUID id = UuidV7.generate();
    stubPayload(List.of(entry(id, null), entry(id, "Override")), Map.of(id, described(id, true)));
    assertThat(reader.payload(share, routine).exercises())
        .extracting(SharedRoutineEntry::custom)
        .containsExactly(false, false);
  }

  @Test
  void should_refusePreviewById_when_callerIsNotTheAddressee() {
    when(shares.findById(share.getId())).thenReturn(Optional.of(share));
    assertThatThrownBy(() -> reader.previewById(OWNER, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routines, entries, users, exercises);
  }

  @Test
  void should_refusePreviewById_when_shareIsALink() {
    share.setShareToken("digest");
    when(shares.findById(share.getId())).thenReturn(Optional.of(share));
    assertThatThrownBy(() -> reader.previewById(RECIPIENT, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
    verifyNoInteractions(routines, entries, users, exercises);
  }

  @Test
  void should_refusePreviewById_when_shareMissing() {
    assertThatThrownBy(() -> reader.previewById(RECIPIENT, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  @Test
  void should_refusePreviewByToken_when_digestUnknown() {
    assertThatThrownBy(() -> reader.previewByToken("A".repeat(41) + "_-"))
        .isInstanceOf(ShareNotAvailableException.class);
    verify(shares).findByShareToken(HexDigest.sha256Hex("A".repeat(41) + "_-"));
  }

  @Test
  void should_previewByToken_when_linkIsAvailable() {
    share.setShareToken(HexDigest.sha256Hex("A".repeat(41) + "_-"));
    when(shares.findByShareToken(share.getShareToken())).thenReturn(Optional.of(share));
    when(routines.findById(routine.getId())).thenReturn(Optional.of(routine));
    stubPayload(List.of(), Map.of());
    assertThat(reader.previewByToken("A".repeat(41) + "_-").routineName()).isEqualTo("Upper");
  }

  @Test
  void should_previewById_when_emailShareIsAvailableToAddressee() {
    when(shares.findById(share.getId())).thenReturn(Optional.of(share));
    when(routines.findById(routine.getId())).thenReturn(Optional.of(routine));
    stubPayload(List.of(), Map.of());
    assertThat(reader.previewById(RECIPIENT, share.getId()).sharedBy())
        .isEqualTo(new SharePerson("Sharer"));
  }

  @Test
  void should_refusePreview_when_shareExpired() {
    share.setExpiresAt(NOW);
    when(shares.findById(share.getId())).thenReturn(Optional.of(share));
    assertThatThrownBy(() -> reader.previewById(RECIPIENT, share.getId()))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  private void assertUnavailable() {
    assertThatThrownBy(() -> reader.requireAvailable(share, NOW))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  private void stubPayload(List<RoutineExercise> rows, Map<UUID, SharedExercise> described) {
    when(entries.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId()))
        .thenReturn(rows);
    when(exercises.describe(eq(OWNER), any())).thenReturn(described);
    User user = new User();
    user.setDisplayName("Sharer");
    user.setEmail("private@example.com");
    when(users.findById(OWNER)).thenReturn(Optional.of(user));
  }

  private static RoutineExercise entry(UUID exerciseId, String customName) {
    RoutineExercise entry = new RoutineExercise();
    entry.setExerciseId(exerciseId);
    entry.setCustomName(customName);
    entry.setKind(RoutineExerciseKind.STRENGTH);
    return entry;
  }

  private static SharedExercise described(UUID id, boolean catalogue) {
    return new SharedExercise(
        id, catalogue, true, "Press", null, null, List.of(), List.of(), List.of());
  }
}
