package com.reprise.routine;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.HexDigest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.routine.dto.request.CreateRoutineShareRequest;
import com.reprise.routine.dto.response.IncomingShareResponse;
import com.reprise.routine.dto.response.OutgoingShareResponse;
import com.reprise.routine.dto.response.OutgoingShareResponse.Kind;
import com.reprise.routine.dto.response.RoutineShareLinkResponse;
import com.reprise.routine.dto.response.SharePerson;
import com.reprise.security.AuthRateLimiter;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class RoutineShareService {
  static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";

  private final RoutineShareRepository shares;
  private final RoutineRepository routines;
  private final RoutineExerciseRepository exercises;
  private final UserRepository users;
  private final AuthRateLimiter limiter;
  private final EntityManager entityManager;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  @Transactional
  public Optional<RoutineShareLinkResponse> share(
      UUID userId, UUID routineId, CreateRoutineShareRequest request) {
    if ((request.email() == null) == (request.link() == null)) {
      throw new InvalidRequestException("Give exactly one of email or link");
    }
    int days =
        request.link() == null || request.link().expiresInDays() == null
            ? 7
            : request.link().expiresInDays();
    if (request.link() != null && days != 1 && days != 7 && days != 30) {
      throw new InvalidRequestException("expiresInDays must be 1, 7 or 30");
    }
    Routine routine = RoutineDetailReader.require(routines, userId, routineId);
    if (request.email() != null) {
      limiter.checkShareEmail(userId);
      // Serialise the duplicate check and insert on the same routine row that delete locks.
      entityManager.lock(routine, LockModeType.PESSIMISTIC_WRITE);
      newEmailShare(userId, routineId, request.email());
      return Optional.empty();
    }
    limiter.checkShareLink(userId);
    return Optional.of(newLink(userId, routineId, request.link().reusable(), days));
  }

  @Transactional
  public void decline(UUID userId, UUID shareId) {
    RoutineShare share =
        shares.findByIdForUpdate(shareId).orElseThrow(ShareNotAvailableException::new);
    Instant now = clock.instant();
    if (!share.isEmail()
        || !userId.equals(share.getSharedWithUserId())
        || share.getStatus() != RoutineShareStatus.PENDING
        || !share.getExpiresAt().isAfter(now)) {
      throw new ShareNotAvailableException();
    }
    share.setStatus(RoutineShareStatus.DECLINED);
    share.setRespondedAt(now);
  }

  @Transactional
  public void revoke(UUID userId, UUID shareId) {
    RoutineShare share =
        shares
            .findByIdForUpdate(shareId)
            .filter(s -> s.isLink() && userId.equals(s.getSharedByUserId()))
            .orElseThrow(ShareNotAvailableException::new);
    if (share.getStatus() == RoutineShareStatus.PENDING) {
      share.setStatus(RoutineShareStatus.REVOKED);
    }
  }

  @Transactional(readOnly = true)
  public CursorPage<IncomingShareResponse> incoming(
      UUID userId, String cursor, int requestedLimit) {
    int limit = new CursorRequest(cursor, requestedLimit).limit();
    InstantPosition after = cursor == null ? null : CursorCodec.decodeInstant(cursor);
    CursorPage<RoutineShare> page =
        page(
            shares.findIncoming(
                userId,
                clock.instant(),
                after != null,
                after == null ? null : after.updatedAt(),
                after == null ? null : after.id(),
                PageRequest.of(0, limit + 1)),
            limit);
    return incomingPage(page);
  }

  @Transactional(readOnly = true)
  public CursorPage<OutgoingShareResponse> outgoing(
      UUID userId, UUID routineId, String cursor, int requestedLimit) {
    int limit = new CursorRequest(cursor, requestedLimit).limit();
    InstantPosition after = cursor == null ? null : CursorCodec.decodeInstant(cursor);
    CursorPage<RoutineShare> page =
        page(
            shares.findOutgoing(
                userId,
                routineId,
                after != null,
                after == null ? null : after.updatedAt(),
                after == null ? null : after.id(),
                PageRequest.of(0, limit + 1)),
            limit);
    Map<UUID, SharePerson> people =
        people(
            page.items().stream()
                .map(RoutineShare::getSharedWithUserId)
                .filter(id -> id != null)
                .distinct()
                .toList());
    Map<UUID, Integer> counts = acceptanceCounts(page.items());
    Instant now = clock.instant();
    return page.map(s -> toOutgoing(s, people, counts, now));
  }

  private CursorPage<IncomingShareResponse> incomingPage(CursorPage<RoutineShare> page) {
    if (page.items().isEmpty()) {
      return new CursorPage<>(List.of(), page.nextCursor(), page.hasMore());
    }
    List<UUID> routineIds =
        page.items().stream().map(RoutineShare::getRoutineId).distinct().toList();
    Map<UUID, Routine> byId =
        routines.findAllById(routineIds).stream().collect(Collectors.toMap(Routine::getId, r -> r));
    Map<UUID, SharePerson> people =
        people(page.items().stream().map(RoutineShare::getSharedByUserId).distinct().toList());
    Map<UUID, Integer> counts = new HashMap<>();
    exercises
        .findByRoutineIdInAndDeletedAtIsNull(routineIds)
        .forEach(e -> counts.merge(e.getRoutineId(), 1, Integer::sum));
    return page.map(
        s ->
            new IncomingShareResponse(
                s.getId(),
                byId.get(s.getRoutineId()).getName(),
                people.get(s.getSharedByUserId()),
                counts.getOrDefault(s.getRoutineId(), 0),
                s.getCreatedAt()));
  }

  private Map<UUID, Integer> acceptanceCounts(List<RoutineShare> page) {
    List<UUID> linkIds =
        page.stream().filter(s -> s.isLink() && s.isReusable()).map(RoutineShare::getId).toList();
    Map<UUID, Integer> counts = new HashMap<>();
    if (!linkIds.isEmpty()) {
      shares
          .countAcceptances(linkIds)
          .forEach(row -> counts.put((UUID) row[0], ((Number) row[1]).intValue()));
    }
    return counts;
  }

  private void newEmailShare(UUID userId, UUID routineId, String email) {
    Instant now = clock.instant();
    users
        .findByEmail(email)
        .filter(u -> !userId.equals(u.getId()))
        .filter(u -> !shares.existsPendingEmail(routineId, u.getId(), now))
        .ifPresent(
            u -> {
              RoutineShare share = newShare(userId, routineId, now.plus(30, ChronoUnit.DAYS));
              share.setSharedWithUserId(u.getId());
              shares.save(share);
            });
  }

  private RoutineShareLinkResponse newLink(
      UUID userId, UUID routineId, boolean reusable, int days) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    RoutineShare share = newShare(userId, routineId, clock.instant().plus(days, ChronoUnit.DAYS));
    share.setShareToken(HexDigest.sha256Hex(raw));
    share.setReusable(reusable);
    shares.save(share);
    return new RoutineShareLinkResponse(
        share.getId(), "/share/" + raw, share.getExpiresAt(), reusable);
  }

  private RoutineShare newShare(UUID userId, UUID routineId, Instant expiresAt) {
    RoutineShare share = new RoutineShare();
    share.setId(UuidV7.generate());
    share.setRoutineId(routineId);
    share.setSharedByUserId(userId);
    share.setStatus(RoutineShareStatus.PENDING);
    share.setExpiresAt(expiresAt);
    return share;
  }

  private Map<UUID, SharePerson> people(Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    return users.findAllById(ids).stream()
        .collect(Collectors.toMap(User::getId, u -> new SharePerson(u.getDisplayName())));
  }

  private static CursorPage<RoutineShare> page(List<RoutineShare> fetched, int limit) {
    return CursorPage.ofEncoded(
        fetched, limit, s -> CursorCodec.encode(new InstantPosition(s.getCreatedAt(), s.getId())));
  }

  private static OutgoingShareResponse toOutgoing(
      RoutineShare share, Map<UUID, SharePerson> people, Map<UUID, Integer> counts, Instant now) {
    RoutineShareStatus status = share.getStatus();
    if (status == RoutineShareStatus.PENDING && !share.getExpiresAt().isAfter(now)) {
      status = RoutineShareStatus.EXPIRED;
    }
    int accepted =
        share.isLink() && share.isReusable()
            ? counts.getOrDefault(share.getId(), 0)
            : status == RoutineShareStatus.ACCEPTED ? 1 : 0;
    return new OutgoingShareResponse(
        share.getId(),
        share.isLink() ? Kind.LINK : Kind.EMAIL,
        status,
        share.getSharedWithUserId() == null ? null : people.get(share.getSharedWithUserId()),
        share.isReusable(),
        share.getExpiresAt(),
        accepted,
        share.getCreatedAt());
  }
}
