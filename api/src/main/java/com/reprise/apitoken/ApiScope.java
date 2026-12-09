package com.reprise.apitoken;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.reprise.exception.InvalidRequestException;

/**
 * Scopes that constrain what an API token is authorised to access.
 *
 * <p>Carries all twelve scope values allowed by the {@code chk_api_token_scopes_scope} constraint
 * ({@code V7__create_api_tokens.sql}, widened by {@code V23__add_places_read_scope.sql}). {@link
 * #wire()} provides the wire representation used in JSON and in PostgreSQL via {@link
 * ApiScopeConverter}, using {@link JsonValue} and {@link JsonCreator} so unknown values are
 * rejected with {@link InvalidRequestException}.
 *
 * <p>Symptom scopes ({@link #SYMPTOMS_READ} and {@link #SYMPTOMS_WRITE}) are creatable on a
 * personal token since sub-project 32 and reach only the {@code /symptoms} and {@code
 * /symptom-issues} REST routes. They are never grantable through OAuth ({@code GrantableScopes}),
 * and sync and the symptom export stay denied to every token.
 */
public enum ApiScope {
  EXERCISES_READ("exercises:read"),
  EXERCISES_WRITE("exercises:write"),
  SESSIONS_READ("sessions:read"),
  SESSIONS_WRITE("sessions:write"),
  ROUTINES_READ("routines:read"),
  ROUTINES_WRITE("routines:write"),
  MEASUREMENTS_READ("measurements:read"),
  MEASUREMENTS_WRITE("measurements:write"),
  SYMPTOMS_READ("symptoms:read"),
  SYMPTOMS_WRITE("symptoms:write"),
  ANALYTICS_READ("analytics:read"),
  PLACES_READ("places:read");

  private static final Map<String, ApiScope> BY_WIRE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(ApiScope::wire, Function.identity()));

  private final String wire;

  ApiScope(String wire) {
    this.wire = wire;
  }

  @JsonValue
  public String wire() {
    return wire;
  }

  /** Like {@link #fromWire} but never throws: an unknown or null value is simply absent. */
  public static Optional<ApiScope> lookup(String wire) {
    return wire == null ? Optional.empty() : Optional.ofNullable(BY_WIRE.get(wire));
  }

  @JsonCreator
  public static ApiScope fromWire(String wire) {
    if (wire == null) {
      throw new InvalidRequestException("Scope must not be null");
    }
    ApiScope scope = BY_WIRE.get(wire);
    if (scope == null) {
      throw new InvalidRequestException("Unknown API token scope: " + wire);
    }
    return scope;
  }
}
