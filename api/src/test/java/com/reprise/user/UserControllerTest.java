package com.reprise.user;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.RateLimitedException;
import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;
import com.reprise.user.dto.request.ChangePasswordRequest;
import com.reprise.user.dto.request.UpdateProfileRequest;
import com.reprise.user.dto.response.UserResponse;

/**
 * A web slice does not load {@code SecurityConfig} — it is a {@code @Configuration}, not one of the
 * web types the slice includes — so without {@code addFilters = false} these requests would meet
 * Boot's default chain and answer 401 before the controller ran. The principal goes into the holder
 * directly for the same reason: the usual request post-processor hands its context to the chain's
 * {@code SecurityContextRepository}, which nothing here would read back. Same reasoning as {@code
 * AuthControllerTest}.
 */
@WebMvcTest(controllers = UserController.class)
@AutoConfigureMockMvc(addFilters = false)
class UserControllerTest {

  private static final String HASH = "$2a$12$notarealhashbutlongenough";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private UserService userService;
  @MockitoBean private AuthRateLimiter rateLimiter;

  private final UUID caller = UuidV7.generate();

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(caller, "user@example.com", Role.USER), null, List.of()));
  }

  /** The holder is thread-local and this thread runs every other test in the class. */
  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  private static UserResponse profile() {
    return new UserResponse(
        UuidV7.generate(),
        "user@example.com",
        "User",
        "en-GB",
        UnitSystem.METRIC,
        "Europe/Istanbul",
        Role.USER,
        Instant.parse("2026-08-11T09:00:00Z"),
        null);
  }

  @Test
  void should_return200WithTheCallersOwnProfile_when_meIsRequested() throws Exception {
    // given: the id comes from the authenticated principal, never from the path or a parameter,
    // so there is no request shape that asks for somebody else's profile
    given(userService.profile(caller)).willReturn(profile());

    // when / then
    mockMvc
        .perform(get("/api/v1/users/me"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("user@example.com"))
        .andExpect(jsonPath("$.displayName").value("User"))
        .andExpect(jsonPath("$.unitSystem").value("METRIC"));
  }

  @Test
  void should_returnScheduledDeletionDate_when_profileHasPendingDeletion() throws Exception {
    // given
    Instant scheduled = Instant.parse("2026-10-27T10:00:00Z");
    UserResponse pendingProfile =
        new UserResponse(
            caller,
            "user@example.com",
            "User",
            "en-GB",
            UnitSystem.METRIC,
            "Europe/Istanbul",
            Role.USER,
            Instant.parse("2026-08-11T09:00:00Z"),
            scheduled);
    given(userService.profile(caller)).willReturn(pendingProfile);

    // when / then
    mockMvc
        .perform(get("/api/v1/users/me"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.deletionScheduledFor").value("2026-10-27T10:00:00Z"));
  }

  @Test
  void should_carryNothingResemblingACredential_when_theProfileIsSerialised() throws Exception {
    // given: a hash the service could only leak by serialising the entity
    given(userService.profile(caller)).willReturn(profile());

    // when / then: asserted on the raw body, because a jsonPath on a field that does not exist
    // passes for the wrong reason — it would pass just as well against an empty document
    mockMvc
        .perform(get("/api/v1/users/me"))
        .andExpect(status().isOk())
        .andExpect(content().string(not(containsString("passwordHash"))))
        .andExpect(content().string(not(containsString(HASH))));
  }

  @Test
  void should_return200AndPassTheNamedFieldsOnly_when_theProfileIsPatched() throws Exception {
    // given
    given(userService.updateProfile(eq(caller), any())).willReturn(profile());

    // when / then
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"x\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.displayName").value("User"));

    // and: the absent fields arrive as null rather than as blanks, which is what lets the
    // service tell "leave it alone" from "set it to nothing"
    verify(userService).updateProfile(caller, new UpdateProfileRequest("x", null, null, null));
  }

  @Test
  void should_return403AndTouchNothing_when_theCallerIsAuthenticatedAsAnotherPrincipalType()
      throws Exception {
    // given: not named in the worklist, which lists AuthController and InviteController — but
    // every route here dereferences the same unguarded principal, and a defect fixed in two of
    // the three places it appears is a defect somebody rediscovers. @AuthenticationPrincipal
    // resolves an unassignable principal to null rather than failing, so this was a 500.
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc
        .perform(get("/api/v1/users/me"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"x\"}"))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\"the old one\",\"newPassword\":\"a whole new password\"}"))
        .andExpect(status().isForbidden());
    verify(userService, never()).profile(any());
    verify(userService, never()).updateProfile(any(), any());
    verify(userService, never()).changePassword(any(), any());
    verify(rateLimiter, never()).checkUser(any());
  }

  @Test
  void should_return400AndPatchNothing_when_aNamedFieldIsEmpty() throws Exception {
    // given: null means "leave it alone" and is the whole meaning of PATCH; "" is a different
    // request, and the DTO was bounds-only, so it reached the service and blanked a display
    // name the account could never have been registered with — @NotBlank is on the same field
    // in RegisterRequest. Nothing downstream objected: the column is nullable and 80 wide.

    // when / then: one field, one entry. An empty value used to trip a length floor and the
    // pattern together, so the errors array carried "size must be between 1 and 80" *and* "must
    // not be blank" for a single mistake — two answers to one question, and the reason the
    // floor is gone.
    for (String body :
        List.of("{\"displayName\":\"\"}", "{\"locale\":\"\"}", "{\"timezone\":\"\"}")) {
      mockMvc
          .perform(patch("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors.length()").value(1))
          .andExpect(jsonPath("$.errors[0].message").value("must not be blank"));
    }
    verify(userService, never()).updateProfile(any(), any());
  }

  @Test
  void should_return400AndPatchNothing_when_aNamedFieldIsOnlyWhitespace() throws Exception {
    // given: a length floor alone admits " ", which is the same defect one space wider — the
    // profile renders blank and the value it replaced is gone. @NotBlank on RegisterRequest
    // rejects it, and a patch must not be able to reach a state registration cannot.

    // when / then
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"   \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("displayName")));
    verify(userService, never()).updateProfile(any(), any());
  }

  @Test
  void should_return200AndLeaveTheFieldAlone_when_thePatchOmitsIt() throws Exception {
    // given: the floor must not turn "leave it alone" into a rejection — that is the request
    // every client makes, and a @NotBlank on a patch field would refuse all of them
    given(userService.updateProfile(eq(caller), any())).willReturn(profile());

    // when / then
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"unitSystem\":\"IMPERIAL\"}"))
        .andExpect(status().isOk());
    verify(userService)
        .updateProfile(caller, new UpdateProfileRequest(null, null, UnitSystem.IMPERIAL, null));
  }

  @Test
  void should_return204AndNoBody_when_thePasswordIsChanged() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\"the old one\",\"newPassword\":\"a whole new password\"}"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    verify(userService)
        .changePassword(caller, new ChangePasswordRequest("the old one", "a whole new password"));
  }

  @Test
  void should_countThePasswordChangeAgainstTheCaller_when_itIsAttempted() throws Exception {
    // given: verifying `currentPassword` costs a bcrypt at strength 12, and nothing counted how
    // often an authenticated caller could ask for one. The bucket has to be the caller's id: the
    // request is authenticated, so keying it on the address would share one budget between
    // everybody behind an office NAT and give a caller with several addresses no budget at all.

    // when
    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\"the old one\",\"newPassword\":\"a whole new password\"}")
                .with(
                    request -> {
                      request.setRemoteAddr("203.0.113.7");
                      return request;
                    }))
        .andExpect(status().isNoContent());

    // then
    verify(rateLimiter).checkUser(caller);
    verify(rateLimiter, never()).checkClient(any());
  }

  @Test
  void should_return429AndNeverVerifyTheCredential_when_theCallersWindowIsSpent() throws Exception {
    // given / when / then: refused before UserService runs, so a request over the limit costs a
    // map lookup rather than the hash the limit exists to stop being bought in quantity
    willThrow(new RateLimitedException(900)).given(rateLimiter).checkUser(any());

    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\"the old one\",\"newPassword\":\"a whole new password\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "900"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    verify(userService, never()).changePassword(any(), any());
  }

  @Test
  void should_return403CurrentPasswordIncorrect_when_theCurrentPasswordIsWrong() throws Exception {
    // given: 401 would read as an expired token to the client, which refreshes, retries and
    // signs the user out over a typo
    willThrow(new IncorrectCurrentPasswordException("Current password is incorrect"))
        .given(userService)
        .changePassword(caller, new ChangePasswordRequest("the old one", "a whole new password"));

    // when / then
    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"currentPassword\":\"the old one\",\"newPassword\":\"a whole new password\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));
  }

  @Test
  void should_return400AndNeverEchoIt_when_theNewPasswordIsTooShort() throws Exception {
    // given / when / then: the same twelve-character floor registration and recovery enforce,
    // and the rejected value stays out of the response — it is a password somebody typed
    mockMvc
        .perform(
            put("/api/v1/users/me/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"the old one\",\"newPassword\":\"short\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("newPassword")))
        .andExpect(content().string(not(containsString("short"))));
    verify(userService, never()).changePassword(any(), any());
  }
}
