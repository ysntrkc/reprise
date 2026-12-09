package com.reprise.oauth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.reprise.apitoken.ApiScope;

/**
 * The scopes an OAuth connection may be granted: every {@link ApiScope} except the symptom pair
 * (Key Decision 6 - sending health records to a third-party model stays a deliberate act).
 */
public final class GrantableScopes {

  public static final Set<ApiScope> ALL =
      Collections.unmodifiableSet(
          EnumSet.complementOf(EnumSet.of(ApiScope.SYMPTOMS_READ, ApiScope.SYMPTOMS_WRITE)));

  private static final String OFFLINE_ACCESS = "offline_access";

  /** What a {@code scope} parameter asked for: what can be granted, and what is withheld. */
  public record Requested(Set<ApiScope> grantable, List<String> unavailable) {}

  private GrantableScopes() {}

  public static List<String> wireNames() {
    return ALL.stream().map(ApiScope::wire).sorted().toList();
  }

  public static Requested parse(String scopeParam) {
    Set<ApiScope> grantable = EnumSet.noneOf(ApiScope.class);
    List<String> unavailable = new ArrayList<>();
    if (scopeParam != null) {
      for (String token : scopeParam.split("\\s+")) {
        classify(token, grantable, unavailable);
      }
    }
    return new Requested(Collections.unmodifiableSet(grantable), List.copyOf(unavailable));
  }

  private static void classify(String token, Set<ApiScope> grantable, List<String> unavailable) {
    if (token.isBlank() || OFFLINE_ACCESS.equals(token)) {
      return;
    }
    ApiScope.lookup(token)
        .ifPresent(
            scope -> {
              if (ALL.contains(scope)) {
                grantable.add(scope);
              } else if (!unavailable.contains(token)) {
                unavailable.add(token);
              }
            });
  }
}
