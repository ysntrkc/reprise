package com.reprise.account;

import java.util.UUID;

/**
 * One owning package's share of an account purge: a hard delete of every row that package holds for
 * the user, tombstones included.
 *
 * <p>Implementations are package-private components in the package that owns the tables, so no
 * repository crosses a package boundary. The purge service runs them inside one transaction in
 * ascending {@link #order()}, which is the foreign-key order: children before the rows they point
 * at, the user row last.
 */
public interface AccountPurger {

  /** Position in the purge; lower runs first. */
  int order();

  /** Deletes the user's rows in this package and returns how many were removed. */
  int purgeUser(UUID userId);
}
