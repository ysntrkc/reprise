package com.reprise.user;

import java.time.Instant;
import java.util.UUID;

/**
 * Stamps {@code users.credentials_changed_at}, and retires an account's entry when the row goes.
 * The write half of the column {@link CredentialsChangedAtReader} answers from.
 *
 * <p>It exists so that changing the column and invalidating the cached copy of it cannot come
 * apart. A service that set the field itself would leave the cache — and so every access token
 * being checked against it — answering with a value the row no longer holds, and nothing would
 * fail: the password would be changed, the sessions swept, and the retired access tokens would go
 * on working. One call does both.
 *
 * <p>Every method here must be called <em>inside the transaction that performs the write</em>, and
 * refuses loudly otherwise. The eviction is hung on that transaction's commit: earlier and a
 * concurrent request reinstalls what was dropped, later and there is nothing left to hang it on.
 *
 * @see CredentialsChangedAtReader
 */
public interface CredentialsChangeRecorder {

  /**
   * Records that this account's credential was set at {@code at}, and arranges for the cached copy
   * to be dropped when the calling transaction commits.
   *
   * <p>The caller must be in a transaction and must still have to flush: this sets a field on a
   * managed entity, it does not write a row.
   *
   * @param at normally {@code clock.instant()}; truncated to the resolution the column stores, so
   *     that the value in the row and the value in a token minted from it are the same number
   */
  void recordChange(User user, Instant at);

  /**
   * Retires an account from the cache because its row is being deleted. Call this from the
   * transaction that performs the delete — {@code AccountPurgeService.purgeDueUser}.
   *
   * <p>It is not optional and it is not symmetry. Nothing in the cache can observe a {@code
   * DELETE}: an entry loaded while the account existed is indistinguishable from a live one, so
   * without this call the JWT filter goes on <b>authenticating that account's access token</b>
   * after the account is gone. The window is {@code CachingCredentialsChangeTracker.MAX_STALENESS},
   * and the account most likely to have a warm entry is precisely the one that has just asked to be
   * deleted.
   *
   * <p>What the caller then sees has changed, and it is worth being exact because it is no longer
   * the symptom to look for: such a request used to fail further in as a 404, and {@code
   * UserService} now answers the ordinary 401 for a principal that does not resolve. So the visible
   * damage is gone and the mechanical fault is not — the filter still admits a deleted account, and
   * every endpoint written after this one has to refuse it on its own. That is the reason to make
   * this call, rather than the status code was.
   *
   * <p>There is no way to make this structural. A bulk {@code DELETE FROM users} emits no JPA event
   * and takes no Java code path an entity listener or a repository hook could catch, so the
   * obligation sits on the caller — which is why it is stated here, on the class, and why {@code
   * AccountPurgeIT} and the schema document's account-purge section hold the purge to it.
   *
   * <p>{@code AccountPurgeService.purgeDueUser} calls this before deleting the user row in the same
   * transaction. The eviction runs after that transaction commits, so a request cannot refill the
   * cache with the old stamp after an early eviction. The cache's own tests guard the timing;
   * {@code AccountPurgeIT} guards the caller and the retired account's access token.
   */
  void forget(UUID userId);
}
