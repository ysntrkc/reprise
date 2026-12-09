package com.reprise.account;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.mockito.InOrder;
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
import com.reprise.user.Role;

/**
 * Controller-slice tests for {@link AccountController}.
 *
 * <p>Verifies request validation, rate limiting ahead of password verification, delegation to
 * {@link AccountDeletionService}, and HTTP status / problem document translation.
 */
@WebMvcTest(controllers = AccountController.class)
@AutoConfigureMockMvc(addFilters = false)
class AccountControllerTest {

  @Autowired private MockMvc mockMvc;
  @MockitoBean private AccountDeletionService service;
  @MockitoBean private AuthRateLimiter rateLimiter;

  private final UUID caller = UuidV7.generate();

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(caller, "user@example.com", Role.USER), null, List.of()));
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_return200AndScheduledDate_when_deletionRequestedWithValidPassword() throws Exception {
    // Given
    Instant scheduledFor = Instant.parse("2026-10-01T10:00:00Z");
    given(service.request(caller, "validPassword"))
        .willReturn(new DeletionScheduleResponse(scheduledFor));

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"validPassword\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.deletionScheduledFor").value("2026-10-01T10:00:00Z"));

    InOrder inOrder = inOrder(rateLimiter, service);
    inOrder.verify(rateLimiter).checkUser(caller);
    inOrder.verify(service).request(caller, "validPassword");
  }

  @Test
  void should_return403CurrentPasswordIncorrect_when_passwordIsWrong() throws Exception {
    // Given
    willThrow(new IncorrectCurrentPasswordException("Current password is incorrect"))
        .given(service)
        .request(caller, "wrongPassword");

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"wrongPassword\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"))
        .andExpect(jsonPath("$.detail").value("Current password is incorrect"));

    InOrder inOrder = inOrder(rateLimiter, service);
    inOrder.verify(rateLimiter).checkUser(caller);
    inOrder.verify(service).request(caller, "wrongPassword");
    inOrder.verifyNoMoreInteractions();
  }

  @Test
  void should_return429AndNeverCallService_when_rateLimiterRejectsCaller() throws Exception {
    // Given
    willThrow(new RateLimitedException(900)).given(rateLimiter).checkUser(caller);

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"validPassword\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "900"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

    verify(rateLimiter).checkUser(caller);
    verify(service, never()).request(any(), any());
  }

  @Test
  void should_return204AndNoBody_when_deletionCancelled() throws Exception {
    // Given / When / Then
    mockMvc
        .perform(delete("/api/v1/account/deletion"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    verify(service).cancel(caller);
    verify(rateLimiter, never()).checkUser(any());
  }

  @Test
  void should_return400AndNeverCallService_when_passwordIsBlank() throws Exception {
    // Given / When / Then
    for (String body : List.of("{\"currentPassword\":\"\"}", "{\"currentPassword\":\"   \"}")) {
      mockMvc
          .perform(
              post("/api/v1/account/deletion")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[*].field").value(hasItem("currentPassword")));
    }

    verify(rateLimiter, never()).checkUser(any());
    verify(service, never()).request(any(), any());
  }

  @Test
  void should_return400AndNeverCallService_when_passwordIsMissing() throws Exception {
    // Given / When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("currentPassword")));

    verify(rateLimiter, never()).checkUser(any());
    verify(service, never()).request(any(), any());
  }

  @Test
  void should_return403AndTouchNothing_when_authenticatedAsUnexpectedPrincipalType()
      throws Exception {
    // Given
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("unexpected-principal", null, List.of()));

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/account/deletion")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"password\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));

    mockMvc
        .perform(delete("/api/v1/account/deletion"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));

    verify(rateLimiter, never()).checkUser(any());
    verify(service, never()).request(any(), any());
    verify(service, never()).cancel(any());
  }
}
