package com.reprise.oauth;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import com.reprise.apitoken.ApiScope;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.oauth.dto.AuthorizationRequestResponse;
import com.reprise.oauth.dto.ConsentRedirectResponse;
import com.reprise.security.JwtService;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/** Validates authorize parameters, stores pending requests and settles them on consent. */
@Service
@RequiredArgsConstructor
class ConsentService {

  private static final String CHALLENGE_PATTERN = "[A-Za-z0-9_-]{43}";

  private final OAuthProperties properties;
  private final PendingRequests requests;
  private final AuthorizationCodes codes;
  private final UserRepository users;
  private final Clock clock;

  /** The first applicable OAuth error code, in the order of the specification. */
  Optional<String> problem(MultiValueMap<String, String> params) {
    String challenge = params.getFirst("code_challenge");
    String resource = params.getFirst("resource");
    if (!"code".equals(params.getFirst("response_type"))) {
      return Optional.of("unsupported_response_type");
    }
    if (challenge == null || !challenge.matches(CHALLENGE_PATTERN)) {
      return Optional.of("invalid_request");
    }
    if (!"S256".equals(params.getFirst("code_challenge_method"))) {
      return Optional.of("invalid_request");
    }
    if (resource != null && !resource.equals(properties.resourceString())) {
      return Optional.of("invalid_target");
    }
    return Optional.empty();
  }

  String open(VerifiedClient client, MultiValueMap<String, String> params) {
    GrantableScopes.Requested parsed = GrantableScopes.parse(params.getFirst("scope"));
    Set<ApiScope> requested =
        parsed.grantable().isEmpty() ? GrantableScopes.ALL : parsed.grantable();
    String resource = params.getFirst("resource");
    return requests.put(
        new PendingRequest(
            null,
            client,
            params.getFirst("state"),
            params.getFirst("code_challenge"),
            resource == null ? properties.resourceString() : resource,
            requested,
            parsed.unavailable(),
            clock.instant().plus(PendingRequests.LIFETIME),
            null));
  }

  AuthorizationRequestResponse describe(String id, UUID user) {
    PendingRequest request = claim(id, user);
    return new AuthorizationRequestResponse(
        request.client().name(),
        request.client().clientHost(),
        request.client().redirectHost(),
        request.client().loopback(),
        wireNames(request.requested()),
        request.unavailable().stream().sorted().toList(),
        request.expiresAt());
  }

  /**
   * Locks the user row so the credentials stamp and the deletion flag are judged against the same
   * state the code is issued under; every refusal happens before the request is consumed.
   */
  @Transactional
  ConsentRedirectResponse approve(
      String id, UUID user, long credentialsStamp, List<String> scopeNames) {
    requireCurrentCredentials(user, credentialsStamp);
    PendingRequest request = claim(id, user);
    Set<ApiScope> chosen = chosenScopes(scopeNames, request);
    PendingRequest consumed = requests.consume(id, user).orElseThrow(ConsentService::notFound);
    String code =
        codes.issue(
            new CodeGrant(
                user, consumed.client(), consumed.codeChallenge(), consumed.resource(), chosen));
    return new ConsentRedirectResponse(
        Redirects.success(
            consumed.client().redirectUri(), code, consumed.state(), properties.issuerString()));
  }

  ConsentRedirectResponse deny(String id, UUID user) {
    PendingRequest consumed = requests.consume(id, user).orElseThrow(ConsentService::notFound);
    return new ConsentRedirectResponse(
        Redirects.error(
            consumed.client().redirectUri(),
            "access_denied",
            "The user declined",
            consumed.state(),
            properties.issuerString()));
  }

  private void requireCurrentCredentials(UUID owner, long credentialsStamp) {
    User user =
        users
            .findByIdForUpdate(owner)
            .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
    if (user.getCredentialsChangedAt() == null
        || JwtService.epochMicros(user.getCredentialsChangedAt()) != credentialsStamp) {
      throw new UnauthenticatedException("Authentication is required");
    }
    if (user.getDeletionRequestedAt() != null) {
      throw new BusinessRuleException("Account deletion is pending");
    }
  }

  private PendingRequest claim(String id, UUID user) {
    return requests.claim(id, user).orElseThrow(ConsentService::notFound);
  }

  private static Set<ApiScope> chosenScopes(List<String> names, PendingRequest request) {
    if (names.isEmpty()) {
      throw new InvalidRequestException("Choose at least one permission to grant");
    }
    Set<ApiScope> chosen = new java.util.HashSet<>();
    for (String name : names) {
      ApiScope scope =
          ApiScope.lookup(name)
              .filter(request.requested()::contains)
              .orElseThrow(
                  () -> new InvalidRequestException("A permission was not part of the request"));
      chosen.add(scope);
    }
    return Set.copyOf(chosen);
  }

  private static List<String> wireNames(Set<ApiScope> scopes) {
    return scopes.stream().map(ApiScope::wire).sorted().toList();
  }

  private static ResourceNotFoundException notFound() {
    return new ResourceNotFoundException("Authorization request not found");
  }
}
