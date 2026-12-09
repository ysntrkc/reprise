package com.reprise.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.apitoken.ApiTokenRevoker;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.oauth.OAuthGrantRevoker;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * Handles account deletion requests and cancellations.
 *
 * <p>The class is package-private while its transactional methods are public so Spring can create
 * transaction proxies without widening the visibility of the service outside the package.
 */
@Service
@RequiredArgsConstructor
class AccountDeletionService {

  private final UserRepository userRepository;
  private final PasswordEncoder passwordEncoder;
  private final ApplicationEventPublisher events;
  private final Clock clock;
  private final ApiTokenRevoker apiTokenRevoker;
  private final OAuthGrantRevoker oauthGrantRevoker;

  @Transactional
  public DeletionScheduleResponse request(UUID userId, String currentPassword) {
    User user =
        userRepository
            .findByIdForUpdate(userId)
            .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
    if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
      throw new IncorrectCurrentPasswordException("Current password is incorrect");
    }
    if (user.getDeletionRequestedAt() != null) {
      throw new DuplicateResourceException("Account deletion is already scheduled");
    }
    if (user.getRole() == Role.ADMIN && userRepository.countByRole(Role.ADMIN) <= 1) {
      throw new BusinessRuleException("The last administrator cannot delete their account");
    }
    Instant requestedAt = clock.instant();
    Instant due = requestedAt.plus(30, ChronoUnit.DAYS);
    user.setDeletionRequestedAt(requestedAt);
    userRepository.save(user);
    apiTokenRevoker.revokeAll(userId);
    oauthGrantRevoker.revokeAll(userId);
    events.publishEvent(new DeletionNotice(userId, user.getEmail(), due, false));
    return new DeletionScheduleResponse(due);
  }

  @Transactional
  public void cancel(UUID userId) {
    User user = require(userId);
    if (user.getDeletionRequestedAt() == null) {
      throw new ResourceNotFoundException("No account deletion is scheduled");
    }
    user.setDeletionRequestedAt(null);
    userRepository.save(user);
    events.publishEvent(new DeletionNotice(userId, user.getEmail(), null, true));
  }

  private User require(UUID userId) {
    return userRepository
        .findById(userId)
        .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
  }
}
