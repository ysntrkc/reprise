package com.reprise.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.auth.dto.request.CreateInviteRequest;
import com.reprise.auth.dto.response.InviteResponse;
import com.reprise.auth.dto.response.InviteSummaryResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.security.AuthProperties;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * Issues, lists, revokes and redeems invitations.
 *
 * <p>The type is package-private — nothing outside {@code com.reprise.auth} may reach it — but its
 * methods are public, which is not the usual "package-private by default". Spring's transaction
 * interceptor computes no attribute for a non-public method ({@code
 * AbstractFallbackTransactionAttributeSource} returns null while {@code
 * AnnotationTransactionAttributeSource} keeps {@code publicMethodsOnly}), so package-private
 * methods here would carry {@code @Transactional} annotations that silently do nothing.
 */
@Service
@RequiredArgsConstructor
class InviteService {

  private static final String CODE_PREFIX = "rpi_";

  /**
   * Package-private rather than private so {@link AuthService} can refuse a duplicate registration
   * in exactly these words. Two wordings would be an oracle: anyone holding one open invite could
   * tell "that address already has an account" from "your code is no good" and enumerate the user
   * list without ever spending the invitation.
   */
  static final String REFUSAL = "Invitation is not valid";

  private final InviteRepository inviteRepository;
  private final UserRepository userRepository;
  private final AuthProperties properties;
  private final Clock clock;

  @Transactional
  public InviteResponse issue(UUID createdBy, CreateInviteRequest request) {
    String rawCode = CODE_PREFIX + TokenHasher.newRawToken();
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    invite.setCodeHash(TokenHasher.sha256Hex(rawCode));
    invite.setCreatedBy(createdBy);
    invite.setEmail(request.email());
    invite.setExpiresAt(clock.instant().plus(Duration.ofDays(request.expiresInDays())));
    Invite saved = inviteRepository.save(invite);
    return new InviteResponse(saved.getId(), rawCode, saved.getEmail(), saved.getExpiresAt());
  }

  @Transactional(readOnly = true)
  public List<InviteSummaryResponse> list() {
    return inviteRepository.findAllByOrderByCreatedAtDesc().stream()
        .map(
            invite ->
                new InviteSummaryResponse(
                    invite.getId(),
                    invite.getEmail(),
                    invite.getExpiresAt(),
                    invite.getAcceptedAt(),
                    invite.getCreatedAt()))
        .toList();
  }

  @Transactional
  public void revoke(UUID id) {
    Invite invite =
        inviteRepository
            .findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("No such invite"));
    // An accepted invite is a historical record of who was let in; deleting it would erase that.
    if (invite.getAcceptedAt() != null) {
      throw new BusinessRuleException("An accepted invite cannot be revoked");
    }
    inviteRepository.delete(invite);
  }

  /**
   * The escape hatch for an empty system, and only for an empty system: the very first account
   * cannot be invited by anyone. Once any user exists this returns false forever, so leaving the
   * property set in production is not an open door.
   *
   * <p>{@code MANDATORY} because the answer is only true for as long as the caller's transaction
   * holds the lock taken below. Given its own transaction this method would release the lock on the
   * way out and go back to answering "yes, the table is empty" to two callers at once.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean isBootstrapCode(String rawCode) {
    String configured = properties.bootstrapInviteCode();
    if (configured == null || configured.isBlank() || !configured.equals(rawCode)) {
      return false;
    }
    // Only the presenter of the real code waits here, and only until whoever is ahead of them
    // has committed or rolled back their registration.
    userRepository.lockBootstrap();
    return !userRepository.existsBy();
  }

  @Transactional(readOnly = true)
  public Invite requireOpenInvite(String rawCode, String email) {
    Invite invite =
        inviteRepository
            .findByCodeHash(TokenHasher.sha256Hex(rawCode))
            // Same message for unknown, expired, accepted and mis-bound: telling the caller
            // which one it was would let them probe for valid codes.
            .orElseThrow(() -> new UnauthenticatedException(REFUSAL));
    if (!invite.isOpen(clock.instant()) || !matchesBoundEmail(invite, email)) {
      throw new UnauthenticatedException(REFUSAL);
    }
    return invite;
  }

  /**
   * Consumes the seat. Conditional on the seat still being open, because {@link #requireOpenInvite}
   * only observed that it was — a plain save would overwrite whoever got there first, and a save of
   * a detached copy whose row has since been revoked would re-insert it as accepted.
   */
  @Transactional
  public void markAccepted(Invite invite, UUID userId) {
    Instant acceptedAt = clock.instant();
    if (inviteRepository.markAccepted(invite.getId(), userId, acceptedAt) == 0) {
      throw new UnauthenticatedException(REFUSAL);
    }
    // The statement above bypasses the persistence context, so the caller's copy is brought
    // level with the row by hand rather than left claiming the seat is still open for the rest
    // of the transaction. A managed copy is therefore flushed once more at commit with the
    // values it already has — a wasted statement on a path taken a handful of times in this
    // system's life, and cheaper than an entity that lies about the seat.
    invite.setAcceptedAt(acceptedAt);
    invite.setAcceptedBy(userId);
  }

  /**
   * Folds case in Java because {@code invites.email} is {@code citext}: the database considers
   * "Ada@Example.com" and "ada@example.com" the same address, and a check that disagreed with it
   * would refuse invitations the schema regards as correctly bound.
   *
   * <p>A null address is refused rather than thrown on. Validation normally stops one arriving, but
   * a NullPointerException here would answer 500 where every other unusable code answers 401 — and
   * that difference is itself an oracle for which codes are bound to an address.
   */
  private boolean matchesBoundEmail(Invite invite, String email) {
    if (invite.getEmail() == null) {
      return true;
    }
    return email != null
        && invite.getEmail().toLowerCase(Locale.ROOT).equals(email.toLowerCase(Locale.ROOT));
  }
}
