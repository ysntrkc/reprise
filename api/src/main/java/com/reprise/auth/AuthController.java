package com.reprise.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.auth.dto.request.ForgotPasswordRequest;
import com.reprise.auth.dto.request.LoginRequest;
import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.auth.dto.request.RegisterRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class AuthController {

  private static final String USER_AGENT = "User-Agent";

  private final AuthService authService;
  private final RefreshRotationService refreshRotationService;
  private final PasswordResetService passwordResetService;
  private final AuthRateLimiter rateLimiter;

  /**
   * Limited on both counters, for a reason the invitation does not cover.
   *
   * <p>The code itself carries 256 bits of randomness and is matched by digest, so there is no
   * cheap guess at it for a limiter to make expensive — that is why this endpoint went out
   * unlimited. What that argument misses is the <em>address</em>: a caller holding one genuinely
   * open invitation can present it with any address they like, and a taken one is refused without
   * spending the seat. So the same code probes candidate after candidate for free until it names
   * somebody who does not have an account, and only that one consumes it. Registration was an
   * account-enumeration oracle for anyone with a seat to their name.
   *
   * <p>The client-address counter is what bounds that walk, because the probing uses one client and
   * a different submitted address every time — the account counter alone sees one attempt per key
   * and never fires. The account counter is checked as well, so a single submitted address cannot
   * be re-probed without limit either. Neither closes the oracle outright, and the API document
   * says so; they price it.
   */
  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  TokenPairResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
    rateLimiter.checkClient(http.getRemoteAddr());
    rateLimiter.checkAccount(request.email());
    return authService.register(request, http.getHeader(USER_AGENT));
  }

  /**
   * Both counters are checked before the credential is looked at, so a request over either limit
   * costs a map lookup rather than a bcrypt comparison — the work the limit exists to stop an
   * attacker buying, and the work whose presence or absence would otherwise time the answer to
   * "does this address have an account?".
   *
   * <p>Every well-formed attempt counts, successes included. That is the documented rule for both
   * budgets — five requests per fifteen minutes from one <em>client</em> address and twenty against
   * one <em>submitted</em> address, counted as attempts and not as failures — and it keeps either
   * counter from ever branching on whether an account exists: a limiter that only counted failures
   * for known addresses would answer the question the identical 401 refuses to.
   *
   * <p>The second counter is keyed on the submitted address exactly as it arrived, before anything
   * has looked for an account under it. A caller who exhausts it learns only what they themselves
   * sent; the count is the same for {@code ada@example.com} and {@code nobody@example.com}, so the
   * 429 carries no more information than the 401 it replaces.
   *
   * <p>The client address comes from {@code getRemoteAddr()}, which is the true caller only because
   * the production profile sets {@code server.forward-headers-strategy}; behind Caddy without it
   * every request carries the proxy's address and one attacker rate-limits the whole user base.
   */
  @PostMapping("/login")
  TokenPairResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
    rateLimiter.checkClient(http.getRemoteAddr());
    rateLimiter.checkAccount(request.email());
    return authService.login(request, http.getHeader(USER_AGENT));
  }

  @PostMapping("/refresh")
  TokenPairResponse refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest http) {
    return refreshRotationService.refresh(request, http.getHeader(USER_AGENT));
  }

  /**
   * 204 and nothing else, for an address that has an account and for one that does not. Both
   * counters are shared with login and checked first for the same reasons: an endpoint that mints a
   * credential and mails it to somebody is worth flooding, and the cost of a known address must not
   * be something a caller can buy in quantity. The account counter additionally caps how many
   * messages one mailbox can be made to receive.
   */
  @PostMapping("/password/forgot")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void forgotPassword(@Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest http) {
    rateLimiter.checkClient(http.getRemoteAddr());
    rateLimiter.checkAccount(request.email());
    passwordResetService.requestReset(request);
  }

  /** Rate-limited too: the token is 256 bits of randomness, and guessing at it is not free. */
  @PostMapping("/password/reset")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void resetPassword(@Valid @RequestBody ResetPasswordRequest request, HttpServletRequest http) {
    rateLimiter.checkClient(http.getRemoteAddr());
    passwordResetService.reset(request);
  }

  /**
   * The one auth endpoint the contract marks "Auth: JWT", so unlike its neighbours it has a caller.
   * The family to revoke is derived from the token in the body <em>and</em> the authenticated
   * principal: a digest alone would let any signed-in caller end a session that is not theirs.
   *
   * <p>Through {@link CurrentUser#require} rather than dereferenced: the argument resolver answers
   * null for a principal of another type, so this was a 500 for a caller the chain had admitted.
   */
  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody RefreshRequest request) {
    refreshRotationService.logout(CurrentUser.require(currentUser).userId(), request);
  }
}
