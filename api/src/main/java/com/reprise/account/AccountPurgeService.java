package com.reprise.account;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import jakarta.annotation.PostConstruct;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Purges one account whose deletion is due, in one transaction: every owning package's {@link
 * AccountPurger} in foreign-key order, the cached credential stamp, then the {@code users} row.
 *
 * <p>The row is re-read under a write lock and the request re-checked, so a cancellation or a
 * change of role that landed after the job listed the user wins. A skipped user is left exactly as
 * it was, and its request date never moves.
 */
@Service
@RequiredArgsConstructor
@Slf4j
class AccountPurgeService {

  private final UserRepository users;
  private final List<AccountPurger> purgers;
  private final CredentialsChangeRecorder credentials;
  private List<AccountPurger> orderedPurgers;

  @PostConstruct
  void validatePurgers() {
    orderedPurgers =
        purgers.stream().sorted(Comparator.comparingInt(AccountPurger::order)).toList();
    List<Integer> orders = orderedPurgers.stream().map(AccountPurger::order).toList();
    if (!orders.equals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9))) {
      throw new IllegalStateException("Account purgers must have exactly orders 1 through 9");
    }
  }

  @Transactional
  public void purgeDueUser(UUID userId, Instant cutoff) {
    User user = users.findByIdForUpdate(userId).orElse(null);
    if (user == null
        || user.getDeletionRequestedAt() == null
        || user.getDeletionRequestedAt().isAfter(cutoff)
        || user.getRole() == Role.ADMIN && users.countByRole(Role.ADMIN) <= 1) {
      log.info("Skipping account purge for userId={}", userId);
      return;
    }
    orderedPurgers.forEach(purger -> purger.purgeUser(userId));
    credentials.forget(userId);
    int deleted = users.purgeById(userId);
    log.info("userId={} table=users rowCount={}", userId, deleted);
  }
}
