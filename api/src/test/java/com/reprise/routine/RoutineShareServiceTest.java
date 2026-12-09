package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.HexDigest;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.RateLimitedException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.routine.dto.request.CreateRoutineShareRequest;
import com.reprise.routine.dto.request.CreateRoutineShareRequest.Link;
import com.reprise.routine.dto.response.OutgoingShareResponse.Kind;
import com.reprise.routine.dto.response.SharePerson;
import com.reprise.security.AuthRateLimiter;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class RoutineShareServiceTest {
  private static final UUID USER = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");
  private static final UUID OTHER = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000002");
  private static final UUID ROUTINE = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000003");
  private static final UUID SHARE = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000004");
  private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
  private static final String EMAIL = "friend@example.com";

  @Mock private RoutineShareRepository shares;
  @Mock private RoutineRepository routines;
  @Mock private RoutineExerciseRepository exercises;
  @Mock private UserRepository users;
  @Mock private AuthRateLimiter limiter;
  @Mock private EntityManager entityManager;
  private RoutineShareService service;

  @BeforeEach
  void setUp() {
    service =
        new RoutineShareService(
            shares,
            routines,
            exercises,
            users,
            limiter,
            entityManager,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void should_insertPendingEmailShare_when_addressBelongsToAnotherUser() {
    ownRoutine();
    when(users.findByEmail(EMAIL)).thenReturn(Optional.of(person(OTHER, "Friend")));
    assertThat(service.share(USER, ROUTINE, email())).isEmpty();
    RoutineShare saved = savedShare();
    assertThat(saved.getId().version()).isEqualTo(7);
    assertThat(saved.getRoutineId()).isEqualTo(ROUTINE);
    assertThat(saved.getSharedByUserId()).isEqualTo(USER);
    assertThat(saved.getSharedWithUserId()).isEqualTo(OTHER);
    assertThat(saved.getStatus()).isEqualTo(RoutineShareStatus.PENDING);
    assertThat(saved.getExpiresAt()).isEqualTo(NOW.plus(30, ChronoUnit.DAYS));
    assertThat(saved.getShareToken()).isNull();
    assertThat(saved.getLinkShareId()).isNull();
    assertThat(saved.isReusable()).isFalse();
    assertThat(
            Arrays.stream(RoutineShare.class.getDeclaredFields())
                .map(java.lang.reflect.Field::getName))
        .doesNotContain("email");
  }

  @Test
  void should_lockRoutineBeforeDeduplication_when_sendingEmail() {
    Routine routine = ownRoutine();
    when(users.findByEmail(EMAIL)).thenReturn(Optional.of(person(OTHER, "Friend")));

    service.share(USER, ROUTINE, email());

    var order = inOrder(limiter, entityManager, shares);
    order.verify(limiter).checkShareEmail(USER);
    order.verify(entityManager).lock(routine, LockModeType.PESSIMISTIC_WRITE);
    order.verify(shares).existsPendingEmail(ROUTINE, OTHER, NOW);
    order.verify(shares).save(any(RoutineShare.class));
  }

  @Test
  void should_doNothing_when_addressUnknown() {
    ownRoutine();
    assertThat(service.share(USER, ROUTINE, email())).isEmpty();
    verify(shares, never()).save(any());
  }

  @Test
  void should_doNothing_when_addressIsTheSharer() {
    ownRoutine();
    when(users.findByEmail(EMAIL)).thenReturn(Optional.of(person(USER, "Me")));
    assertThat(service.share(USER, ROUTINE, email())).isEmpty();
    verify(shares, never()).save(any());
  }

  @Test
  void should_doNothing_when_pendingEmailShareExists() {
    ownRoutine();
    when(users.findByEmail(EMAIL)).thenReturn(Optional.of(person(OTHER, "Friend")));
    when(shares.existsPendingEmail(ROUTINE, OTHER, NOW)).thenReturn(true);
    assertThat(service.share(USER, ROUTINE, email())).isEmpty();
    verify(shares, never()).save(any());
  }

  static Stream<Arguments> invalidChoices() {
    return Stream.of(
        Arguments.of(new CreateRoutineShareRequest(null, null)),
        Arguments.of(new CreateRoutineShareRequest(EMAIL, new Link(false, null))));
  }

  @ParameterizedTest
  @MethodSource("invalidChoices")
  void should_refuse_when_bothOrNeitherOfEmailAndLink(CreateRoutineShareRequest request) {
    assertThatThrownBy(() -> service.share(USER, ROUTINE, request))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Give exactly one of email or link");
    verifyNoInteractions(routines, limiter, shares, users);
  }

  @Test
  void should_refuse_when_expiresInDaysIs2() {
    assertThatThrownBy(
            () ->
                service.share(
                    USER, ROUTINE, new CreateRoutineShareRequest(null, new Link(false, 2))))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("expiresInDays must be 1, 7 or 30");
    verifyNoInteractions(routines, limiter, shares);
  }

  @Test
  void should_default_to_sevenDaysAndOnePerson_when_linkOptionsOmitted() {
    ownRoutine();
    var response =
        service
            .share(USER, ROUTINE, new CreateRoutineShareRequest(null, new Link(false, null)))
            .orElseThrow();
    assertThat(response.expiresAt()).isEqualTo(NOW.plus(7, ChronoUnit.DAYS));
    assertThat(response.reusable()).isFalse();
    assertThat(savedShare().isReusable()).isFalse();
    verify(limiter).checkShareLink(USER);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 7, 30})
  void should_storeDigestNotRawToken_when_creatingLink(int days) {
    ownRoutine();
    var response =
        service
            .share(USER, ROUTINE, new CreateRoutineShareRequest(null, new Link(true, days)))
            .orElseThrow();
    String raw = response.url().substring(7);
    RoutineShare saved = savedShare();
    assertThat(response.url()).startsWith("/share/");
    assertThat(raw).hasSize(43).matches("[A-Za-z0-9_-]+");
    assertThat(saved.getShareToken()).isEqualTo(HexDigest.sha256Hex(raw)).isNotEqualTo(raw);
    assertThat(response.id()).isEqualTo(saved.getId());
    assertThat(response.expiresAt()).isEqualTo(NOW.plus(days, ChronoUnit.DAYS));
    assertThat(saved.getExpiresAt()).isEqualTo(response.expiresAt());
    assertThat(saved.getStatus()).isEqualTo(RoutineShareStatus.PENDING);
    assertThat(saved.getSharedWithUserId()).isNull();
    assertThat(saved.isReusable()).isTrue();
  }

  @Test
  void should_rateLimitBeforeLookup_when_sendingEmail() {
    ownRoutine();
    doThrow(new RateLimitedException(60)).when(limiter).checkShareEmail(USER);
    assertThatThrownBy(() -> service.share(USER, ROUTINE, email()))
        .isInstanceOf(RateLimitedException.class);
    verifyNoInteractions(users, shares, entityManager);
  }

  @Test
  void should_refuseLink_when_rateLimited() {
    ownRoutine();
    doThrow(new RateLimitedException(60)).when(limiter).checkShareLink(USER);
    assertThatThrownBy(
            () ->
                service.share(
                    USER, ROUTINE, new CreateRoutineShareRequest(null, new Link(false, null))))
        .isInstanceOf(RateLimitedException.class);
    verifyNoInteractions(shares);
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "deleted", "other"})
  void should_refuseSharing_when_routineIsNotOwnAndLive(String condition) {
    if (!condition.equals("missing")) {
      Routine routine = ownRoutine();
      if (condition.equals("deleted")) routine.setDeletedAt(NOW);
      else routine.setOwnerId(OTHER);
    }
    assertThatThrownBy(() -> service.share(USER, ROUTINE, email()))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(limiter, users, shares);
  }

  @Test
  void should_declineOnlyOwnPendingEmailShare() {
    RoutineShare share = share(false);
    when(shares.findByIdForUpdate(SHARE)).thenReturn(Optional.of(share));
    service.decline(OTHER, SHARE);
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.DECLINED);
    assertThat(share.getRespondedAt()).isEqualTo(NOW);
  }

  @Test
  void should_refuseDecline_when_shareExpiresWhileAcquiringLock() {
    RoutineShare share = share(false);
    AtomicReference<Instant> current = new AtomicReference<>(NOW);
    Clock advancingClock = mock(Clock.class);
    when(advancingClock.instant()).thenAnswer(invocation -> current.get());
    service =
        new RoutineShareService(
            shares, routines, exercises, users, limiter, entityManager, advancingClock);
    when(shares.findByIdForUpdate(SHARE))
        .thenAnswer(
            invocation -> {
              current.set(NOW.plusSeconds(120));
              return Optional.of(share);
            });

    assertThatThrownBy(() -> service.decline(OTHER, SHARE))
        .isInstanceOf(ShareNotAvailableException.class);
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.PENDING);
    assertThat(share.getRespondedAt()).isNull();
    var order = inOrder(shares, advancingClock);
    order.verify(shares).findByIdForUpdate(SHARE);
    order.verify(advancingClock).instant();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"missing", "other", "expired", "boundary", "accepted", "link", "acceptance"})
  void should_refuseDecline_when_shareIsUnavailable(String condition) {
    RoutineShare share = share(false);
    switch (condition) {
      case "other" -> share.setSharedWithUserId(USER);
      case "expired" -> share.setExpiresAt(NOW.minusSeconds(1));
      case "boundary" -> share.setExpiresAt(NOW);
      case "accepted" -> share.setStatus(RoutineShareStatus.ACCEPTED);
      case "link" -> share.setShareToken("digest");
      case "acceptance" -> share.setLinkShareId(ROUTINE);
      default -> {}
    }
    when(shares.findByIdForUpdate(SHARE))
        .thenReturn(condition.equals("missing") ? Optional.empty() : Optional.of(share));
    assertThatThrownBy(() -> service.decline(OTHER, SHARE))
        .isInstanceOf(ShareNotAvailableException.class);
    assertThat(share.getRespondedAt()).isNull();
  }

  @Test
  void should_revoke_when_ownPendingLink() {
    RoutineShare share = share(true);
    when(shares.findByIdForUpdate(SHARE)).thenReturn(Optional.of(share));
    service.revoke(USER, SHARE);
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.REVOKED);
  }

  @Test
  void should_revokeIdempotently_when_alreadyRevoked() {
    RoutineShare share = share(true);
    share.setStatus(RoutineShareStatus.REVOKED);
    share.setRespondedAt(NOW.minusSeconds(1));
    when(shares.findByIdForUpdate(SHARE)).thenReturn(Optional.of(share));
    service.revoke(USER, SHARE);
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.REVOKED);
    assertThat(share.getRespondedAt()).isEqualTo(NOW.minusSeconds(1));
  }

  @Test
  void should_refuseRevoke_when_callerIsNotSharer() {
    when(shares.findByIdForUpdate(SHARE)).thenReturn(Optional.of(share(true)));
    assertThatThrownBy(() -> service.revoke(OTHER, SHARE))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  @Test
  void should_refuseRevoke_when_shareIsEmail() {
    when(shares.findByIdForUpdate(SHARE)).thenReturn(Optional.of(share(false)));
    assertThatThrownBy(() -> service.revoke(USER, SHARE))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  @Test
  void should_refuseRevoke_when_shareIsMissing() {
    assertThatThrownBy(() -> service.revoke(USER, SHARE))
        .isInstanceOf(ShareNotAvailableException.class);
  }

  @Test
  void should_reportExpired_when_pendingLinkPastExpiry() {
    RoutineShare share = share(true);
    share.setExpiresAt(NOW.minusSeconds(1));
    outgoingRows(share);
    var response = service.outgoing(USER, null, null, 50).items().getFirst();
    assertThat(response.status()).isEqualTo(RoutineShareStatus.EXPIRED);
    assertThat(response.kind()).isEqualTo(Kind.LINK);
    assertThat(response.recipient()).isNull();
    assertThat(response.acceptedCount()).isZero();
    assertThat(share.getStatus()).isEqualTo(RoutineShareStatus.PENDING);
  }

  @Test
  void should_countAcceptances_when_reusableLinkListed() {
    RoutineShare share = share(true);
    share.setReusable(true);
    outgoingRows(share);
    when(shares.countAcceptances(List.of(SHARE)))
        .thenReturn(List.<Object[]>of(new Object[] {SHARE, 3L}));
    assertThat(service.outgoing(USER, null, null, 50).items().getFirst().acceptedCount())
        .isEqualTo(3);
    verify(shares).countAcceptances(List.of(SHARE));
  }

  @Test
  void should_batchRecipientsAndCountSingleAcceptance_when_listingEmailShares() {
    RoutineShare share = share(false);
    share.setStatus(RoutineShareStatus.ACCEPTED);
    outgoingRows(share);
    when(users.findAllById(List.of(OTHER))).thenReturn(List.of(person(OTHER, "Friend")));
    var response = service.outgoing(USER, null, null, 50).items().getFirst();
    assertThat(response.kind()).isEqualTo(Kind.EMAIL);
    assertThat(response.recipient()).isEqualTo(new SharePerson("Friend"));
    assertThat(response.acceptedCount()).isEqualTo(1);
    verify(users).findAllById(List.of(OTHER));
    verify(users, never()).findById(any());
  }

  @Test
  void should_encodeCreatedAtAndDecodeCursor_when_listingOutgoing() {
    RoutineShare share = share(true);
    String cursor = CursorCodec.encode(new InstantPosition(NOW.plusSeconds(1), OTHER));
    when(shares.findOutgoing(USER, ROUTINE, true, NOW.plusSeconds(1), OTHER, PageRequest.of(0, 2)))
        .thenReturn(List.of(share, share(true)));
    var page = service.outgoing(USER, ROUTINE, cursor, 1);
    assertThat(page.items()).hasSize(1);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decodeInstant(page.nextCursor()))
        .isEqualTo(new InstantPosition(NOW, SHARE));
  }

  @Test
  void should_batchLiveExerciseCountsAndPeople_when_listingIncoming() {
    RoutineShare share = share(false);
    when(shares.findIncoming(OTHER, NOW, false, null, null, PageRequest.of(0, 2)))
        .thenReturn(List.of(share, share(false)));
    Routine routine = new Routine();
    routine.setId(ROUTINE);
    routine.setName("Strength");
    RoutineExercise exercise = new RoutineExercise();
    exercise.setRoutineId(ROUTINE);
    when(routines.findAllById(List.of(ROUTINE))).thenReturn(List.of(routine));
    when(users.findAllById(List.of(USER))).thenReturn(List.of(person(USER, "Sharer")));
    when(exercises.findByRoutineIdInAndDeletedAtIsNull(List.of(ROUTINE)))
        .thenReturn(List.of(exercise));
    var page = service.incoming(OTHER, null, 1);
    var response = page.items().getFirst();
    assertThat(response.routineName()).isEqualTo("Strength");
    assertThat(response.sharedBy()).isEqualTo(new SharePerson("Sharer"));
    assertThat(response.exerciseCount()).isEqualTo(1);
    assertThat(response.createdAt()).isEqualTo(NOW);
    assertThat(response.id()).isEqualTo(SHARE);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decodeInstant(page.nextCursor()))
        .isEqualTo(new InstantPosition(NOW, SHARE));
    verify(routines).findAllById(List.of(ROUTINE));
    verify(users).findAllById(List.of(USER));
    verify(exercises).findByRoutineIdInAndDeletedAtIsNull(List.of(ROUTINE));
  }

  @Test
  void should_decodeIncomingCursor_when_listingNextPage() {
    String cursor = CursorCodec.encode(new InstantPosition(NOW, SHARE));
    when(shares.findIncoming(OTHER, NOW, true, NOW, SHARE, PageRequest.of(0, 51)))
        .thenReturn(List.of());
    assertThat(service.incoming(OTHER, cursor, 0).items()).isEmpty();
    verifyNoInteractions(users, routines, exercises);
  }

  @Test
  void should_refuseInvalidPaging_when_listingShares() {
    assertThatThrownBy(() -> service.incoming(USER, "bad", 50))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.outgoing(USER, null, null, 201))
        .isInstanceOf(InvalidRequestException.class);
    verifyNoInteractions(shares);
  }

  private Routine ownRoutine() {
    Routine routine = new Routine();
    routine.setId(ROUTINE);
    routine.setOwnerId(USER);
    when(routines.findById(ROUTINE)).thenReturn(Optional.of(routine));
    return routine;
  }

  private RoutineShare savedShare() {
    var captor = ArgumentCaptor.forClass(RoutineShare.class);
    verify(shares).save(captor.capture());
    return captor.getValue();
  }

  private void outgoingRows(RoutineShare share) {
    when(shares.findOutgoing(USER, null, false, null, null, PageRequest.of(0, 51)))
        .thenReturn(List.of(share));
  }

  private static CreateRoutineShareRequest email() {
    return new CreateRoutineShareRequest(EMAIL, null);
  }

  private static User person(UUID id, String displayName) {
    User user = new User();
    user.setId(id);
    user.setDisplayName(displayName);
    return user;
  }

  private static RoutineShare share(boolean link) {
    RoutineShare share = new RoutineShare();
    share.setId(SHARE);
    share.setRoutineId(ROUTINE);
    share.setSharedByUserId(USER);
    share.setSharedWithUserId(link ? null : OTHER);
    share.setShareToken(link ? "digest" : null);
    share.setStatus(RoutineShareStatus.PENDING);
    share.setExpiresAt(NOW.plusSeconds(60));
    ReflectionTestUtils.setField(share, "createdAt", NOW);
    return share;
  }
}
