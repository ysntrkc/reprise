package com.reprise.security;

import java.util.UUID;

import com.reprise.exception.ForbiddenOperationException;
import com.reprise.user.Role;

/**
 * The authenticated caller, as every controller sees it through {@code @AuthenticationPrincipal}.
 * Carries the id services filter by — never the entity, so no controller can reach the hash.
 */
public record CurrentUser(UUID userId, String email, Role role) {

  /**
   * The guard every {@code @AuthenticationPrincipal CurrentUser} parameter needs before it is
   * dereferenced.
   *
   * <p>{@code AuthenticationPrincipalArgumentResolver} runs with {@code errorOnInvalidType} false,
   * so a principal it cannot assign to the parameter's type arrives as {@code null} rather than as
   * a failure. Every handler then dereferenced it, and a caller the chain had authenticated under
   * any other principal type got a {@code NullPointerException} — a 500 for a request the endpoint
   * simply has no answer for, from code whose only visible bug is that it looks correct.
   *
   * <p>There is one principal type today and the next one is already planned (the personal API
   * token an MCP client presents), so this is a shape a handler will meet rather than a
   * contrivance. 403 and not 401: the caller <em>is</em> authenticated, they are holding the wrong
   * kind of credential for this operation, and the wording is the chain's own denial handler's so
   * the two refusals cannot be told apart.
   *
   * <p>Not solvable by {@code errorOnInvalidType = true}, which throws {@code ClassCastException} —
   * a 500 by another route.
   */
  public static CurrentUser require(CurrentUser principal) {
    if (principal == null) {
      throw new ForbiddenOperationException("Operation is not permitted");
    }
    return principal;
  }
}
