package com.reprise.security;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.reprise.exception.UnauthenticatedException;

import lombok.RequiredArgsConstructor;

/**
 * Runs after the API-token filter, skips {@code rpr_} bearers and never overwrites an existing
 * authentication. Turns a JWT bearer into an authenticated principal. A missing or unusable token
 * leaves the context empty and lets the chain answer: authorisation then routes the request to the
 * entry point, which renders the same 401 problem document as every other error. The filter
 * deliberately does not write a response itself — one renderer, one shape.
 *
 * <p>One failure is deliberately <em>not</em> caught. {@code JwtService.parseVerified} reads the
 * account's credential stamp, so it can now fail on the database rather than only on the token, and
 * a {@code DataAccessException} is not an {@code UnauthenticatedException}. Dressing an outage as a
 * 401 would tell the client to re-authenticate against a database that is down, hide the outage
 * behind a credential error, and quietly extend constraint 16's indistinguishability — which exists
 * to hide which guess was wrong, not to hide that the server is broken. It therefore escapes to the
 * container and is rendered by the error controller, so "one renderer, one shape" holds for every
 * refusal and not for that. No filter-thrown exception in this application renders as RFC 9457
 * today; giving this one its own would take a custom {@code ErrorController}, which is a change for
 * every filter rather than for this one.
 *
 * <p>Not a Spring bean: {@code SecurityConfig} constructs it for the one chain that uses it. A
 * {@code Filter} bean is registered with the servlet container too, which would run a second copy
 * outside that chain, and would put this filter into every {@code @WebMvcTest} slice — where the
 * {@code JwtService} it needs is not.
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
  private static final String PREFIX = "Bearer ";

  private final JwtService jwtService;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    if (SecurityContextHolder.getContext().getAuthentication() != null) {
      filterChain.doFilter(request, response);
      return;
    }
    String header = request.getHeader("Authorization");
    // Case-insensitively: RFC 7235 §2.1 makes the auth-scheme so, and several HTTP clients
    // normalise header values to lower case on the way out. Matched case-sensitively, "bearer
    // <a perfectly good token>" met the same 401 as a forged one, with nothing anywhere to say
    // the credential was fine and only its spelling was not. Only the scheme is relaxed — the
    // token itself is compared by the parser, which is case-sensitive as base64url requires.
    if (header != null && header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
      String bearer = header.substring(PREFIX.length());
      if (bearer.startsWith("rpr_")) {
        filterChain.doFilter(request, response);
        return;
      }
      authenticate(bearer);
    }
    filterChain.doFilter(request, response);
  }

  private void authenticate(String token) {
    try {
      VerifiedAccessToken verified = jwtService.parseVerified(token);
      CurrentUser user = verified.user();
      var authority = new SimpleGrantedAuthority("ROLE_" + user.role().name());
      var authentication = new UsernamePasswordAuthenticationToken(user, null, List.of(authority));
      authentication.setDetails(new JwtCredentialStamp(verified.credentialsStamp()));
      SecurityContextHolder.getContext().setAuthentication(authentication);
    } catch (UnauthenticatedException e) {
      // Never rethrow: an exception here escapes the dispatcher and becomes a 500. The message
      // is logged, never echoed — and it is the same for every rejection anyway.
      LOG.debug("Rejected bearer token: {}", e.getMessage());
      SecurityContextHolder.clearContext();
    }
  }
}
