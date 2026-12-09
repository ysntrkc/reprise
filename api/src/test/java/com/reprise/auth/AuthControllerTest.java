package com.reprise.auth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.auth.dto.request.ForgotPasswordRequest;
import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.RateLimitedException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;
import com.reprise.user.UnitSystem;
import com.reprise.user.dto.response.UserResponse;

/**
 * A web slice does not load {@code SecurityConfig} — it is a {@code @Configuration}, not one of the
 * web types the slice includes — so without {@code addFilters = false} these requests would meet
 * Boot's default chain and answer 401 before the controller ran. Same reasoning as {@code
 * GlobalExceptionHandlerTest}.
 */
@WebMvcTest(controllers = AuthController.class)
@AutoConfigureMockMvc(addFilters = false)
class AuthControllerTest {

  @Autowired private MockMvc mockMvc;
  @MockitoBean private AuthService authService;
  @MockitoBean private RefreshRotationService refreshRotationService;
  @MockitoBean private PasswordResetService passwordResetService;
  @MockitoBean private AuthRateLimiter rateLimiter;

  /** The holder is thread-local and this thread runs every other test in the class. */
  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  private static TokenPairResponse pair() {
    return new TokenPairResponse(
        "access",
        "refresh",
        900,
        new UserResponse(
            UuidV7.generate(),
            "user@example.com",
            "User",
            "en-GB",
            UnitSystem.METRIC,
            "Europe/Istanbul",
            Role.USER,
            Instant.parse("2026-08-11T09:00:00Z"),
            null));
  }

  @Test
  void should_return201WithTokens_when_registrationSucceeds() throws Exception {
    // given
    given(authService.register(any(), any())).willReturn(pair());

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"inviteCode\":\"rpi_x\",\"email\":\"user@example.com\","
                        + "\"password\":\"correct horse battery\",\"displayName\":\"User\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.accessToken").value("access"))
        .andExpect(jsonPath("$.user.email").value("user@example.com"));
  }

  @Test
  void should_countTheAttemptAgainstBothWindows_when_registering() throws Exception {
    // given: registration is an account-existence oracle for anyone holding one open invite. A
    // taken address is refused without spending the seat, so the same code probes address after
    // address for nothing; a free one consumes it. The invitation is 256 bits and cannot be
    // guessed, but the addresses being tried against it can, and nothing counted them.
    given(authService.register(any(), any())).willReturn(pair());

    // when
    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"inviteCode\":\"rpi_x\",\"email\":\"user@example.com\","
                        + "\"password\":\"correct horse battery\",\"displayName\":\"User\"}")
                .with(
                    request -> {
                      request.setRemoteAddr("203.0.113.7");
                      return request;
                    }))
        .andExpect(status().isCreated());

    // then: the client-address counter is what bounds the probing — one code walked down a
    // list of candidate addresses fills no single account window, because each address it tries
    // is a window of its own. The account counter is checked too, so a taken address cannot be
    // retried indefinitely to time the refusal.
    verify(rateLimiter).checkClient("203.0.113.7");
    verify(rateLimiter).checkAccount("user@example.com");
  }

  @Test
  void should_return429AndNeverReachTheInvitation_when_registrationIsOverTheLimit()
      throws Exception {
    // given / when / then: refused before AuthService runs, so a probe over the limit costs
    // neither an invite lookup nor a bcrypt
    willThrow(new RateLimitedException(900)).given(rateLimiter).checkClient(any());

    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"inviteCode\":\"rpi_x\",\"email\":\"user@example.com\","
                        + "\"password\":\"correct horse battery\",\"displayName\":\"User\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "900"));
    verify(authService, never()).register(any(), any());
  }

  @Test
  void should_return400WithFieldErrors_when_passwordIsTooShort() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"inviteCode\":\"rpi_x\",\"email\":\"user@example.com\","
                        + "\"password\":\"short\",\"displayName\":\"User\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("password")));
  }

  @Test
  void should_neverEchoTheSubmittedPassword_when_validationFails() throws Exception {
    // given / when / then: field errors name the field, never the value
    mockMvc
        .perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"inviteCode\":\"rpi_x\",\"email\":\"not-an-email\","
                        + "\"password\":\"hunter2hunter2\",\"displayName\":\"User\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(not(containsString("hunter2hunter2"))));
  }

  @Test
  void should_return200WithTokens_when_loginSucceeds() throws Exception {
    // given
    given(authService.login(any(), any())).willReturn(pair());

    // when / then: a login creates no resource, so 200 and not the 201 registration answers
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"correct horse\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.refreshToken").value("refresh"))
        .andExpect(jsonPath("$.expiresIn").value(900))
        .andExpect(jsonPath("$.user.role").value("USER"));
  }

  @Test
  void should_return200WithANewPair_when_refreshSucceeds() throws Exception {
    // given
    given(refreshRotationService.refresh(any(), any())).willReturn(pair());

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"8f3a\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.refreshToken").value("refresh"))
        .andExpect(jsonPath("$.accessToken").value("access"));
  }

  @Test
  void should_return400_when_refreshIsCalledWithNoToken() throws Exception {
    // given / when / then: an empty body is a malformed request, not a rejected credential —
    // the 401 path belongs to values that were actually looked up
    mockMvc
        .perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("refreshToken")));
  }

  @Test
  void should_return204AndRevokeTheCallersFamily_when_loggingOut() throws Exception {
    // given: logout is the one auth endpoint behind a JWT, so the family acted on is derived
    // from the authenticated caller and the token together — never from the body alone.
    // The principal goes into the holder directly rather than through the usual request
    // post-processor: that one hands the context to the chain's SecurityContextRepository, and
    // this slice runs with addFilters = false, so nothing would ever read it back.
    UUID caller = UuidV7.generate();
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(caller, "user@example.com", Role.USER), null, List.of()));

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/logout")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"8f3a\"}"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    verify(refreshRotationService).logout(caller, new RefreshRequest("8f3a"));
  }

  @Test
  void should_return403AndRevokeNothing_when_theCallerIsAuthenticatedAsAnotherPrincipalType()
      throws Exception {
    // given: an authenticated request whose principal is not a CurrentUser. There is one
    // principal type in this application today and the next one is already planned — the API
    // token an MCP client presents — so this is a shape a handler will meet, not a contrivance.
    // @AuthenticationPrincipal resolves a principal it cannot assign to null rather than
    // failing, so the dereference below it was an NPE that left the chain as a 500: an internal
    // error for a request the endpoint simply has no answer for.
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then: authenticated but not entitled, in the same words the chain's own denial
    // handler uses
    mockMvc
        .perform(
            post("/api/v1/auth/logout")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"8f3a\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    verify(refreshRotationService, never()).logout(any(), any());
  }

  @Test
  void should_countTheAttemptAgainstTheCallersAddress_when_loggingIn() throws Exception {
    // given: the window is per caller, so the address the limiter is given has to come from the
    // request. A constant here — or the container's own address — would make one attacker's
    // guessing lock out every user at once.
    given(authService.login(any(), any())).willReturn(pair());

    // when
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"correct horse\"}")
                .with(
                    request -> {
                      request.setRemoteAddr("203.0.113.7");
                      return request;
                    }))
        .andExpect(status().isOk());

    // then
    verify(rateLimiter).checkClient("203.0.113.7");
    // and: against the address that was typed in, too. IP diversity is cheap, so the per-client
    // window alone never fills under an attack spread across a botnet — the submitted address is
    // the one thing every request in that attack has in common.
    verify(rateLimiter).checkAccount("user@example.com");
  }

  @Test
  void should_countTheAttemptAgainstTheSubmittedAccount_when_aResetIsRequested() throws Exception {
    // given / when: this endpoint mints a credential and mails it to whoever owns the address,
    // so one address being asked for a link over and over is worth counting on its own
    mockMvc
        .perform(
            post("/api/v1/auth/password/forgot")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\"}"))
        .andExpect(status().isNoContent());

    // then
    verify(rateLimiter).checkAccount("user@example.com");
  }

  @Test
  void should_refuseBeforeTheAccountIsTouched_when_theAccountWindowIsSpent() throws Exception {
    // given: the account counter refuses, the client-address counter does not. The refusal must
    // land before AuthService is entered: a 429 raised after the credential had been looked up
    // would cost a bcrypt for an existing account and nothing for an unknown one, and the
    // response time would answer the question the identical 401 refuses to.
    willThrow(new RateLimitedException(900)).given(rateLimiter).checkAccount(any());

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"correct horse\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "900"));
    verify(authService, never()).login(any(), any());
  }

  @Test
  void should_return429WithRetryAfter_when_theLimiterRejects() throws Exception {
    // given: the refusal has to land before the credential is looked at. Checking afterwards
    // would leave every guess costing a password hash, which is the work the limit exists to
    // stop, and would let the response time answer questions the 401 refuses to.
    willThrow(new RateLimitedException(600)).given(rateLimiter).checkClient(any());

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"wrong\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "600"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    verify(authService, never()).login(any(), any());
  }

  @Test
  void should_return204AndSayNothingElse_when_aResetIsRequested() throws Exception {
    // given / when: the address is not looked up here — whether it has an account is exactly
    // what the answer must not carry, so the endpoint has one response and no body
    mockMvc
        .perform(
            post("/api/v1/auth/password/forgot")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\"}")
                .with(
                    request -> {
                      request.setRemoteAddr("203.0.113.7");
                      return request;
                    }))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    // then: counted against the caller's own window, like login — an endpoint that mints a
    // credential and posts it to somebody is worth flooding
    verify(rateLimiter).checkClient("203.0.113.7");
    verify(passwordResetService).requestReset(new ForgotPasswordRequest("user@example.com"));
  }

  @Test
  void should_return204_when_aNewPasswordIsChosen() throws Exception {
    // given / when
    mockMvc
        .perform(
            post("/api/v1/auth/password/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"8f3a\",\"newPassword\":\"a whole new password\"}"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    // then
    verify(rateLimiter).checkClient(any());
    verify(passwordResetService).reset(new ResetPasswordRequest("8f3a", "a whole new password"));
  }

  @Test
  void should_return400AndNeverEchoIt_when_theNewPasswordIsTooShort() throws Exception {
    // given / when / then: the same floor registration enforces, and the rejected value stays
    // out of the response — it is a password somebody typed
    mockMvc
        .perform(
            post("/api/v1/auth/password/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"8f3a\",\"newPassword\":\"hunter2\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("newPassword")))
        .andExpect(content().string(not(containsString("hunter2"))));
    verify(passwordResetService, never()).reset(any());
  }

  @Test
  void should_return401Problem_when_credentialsAreRejected() throws Exception {
    // given
    willThrow(new UnauthenticatedException("Email or password is incorrect"))
        .given(authService)
        .login(any(), any());

    // when / then
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"wrong\"}"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }
}
