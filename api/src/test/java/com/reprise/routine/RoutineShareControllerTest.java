package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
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

import com.reprise.common.dto.CursorPage;
import com.reprise.exception.OwnShareAcceptanceException;
import com.reprise.exception.RateLimitedException;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.routine.dto.response.AcceptedShareResponse;
import com.reprise.routine.dto.response.RoutineShareLinkResponse;
import com.reprise.routine.dto.response.SharePerson;
import com.reprise.routine.dto.response.SharedRoutinePayload;
import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@WebMvcTest(controllers = RoutineShareController.class)
@AutoConfigureMockMvc(addFilters = false)
class RoutineShareControllerTest {
  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ID = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final String TOKEN = "A".repeat(41) + "_-";
  private static final String SHARE = "/api/v1/routines/{id}/shares";
  private static final String ONE = "/api/v1/routine-shares/{id}";
  private static final String TOKEN_ROUTE = "/api/v1/routine-shares/token/{token}";
  @Autowired private MockMvc mockMvc;
  @MockitoBean private RoutineShareService shareService;
  @MockitoBean private RoutineShareAcceptor acceptor;
  @MockitoBean private SharedRoutineReader reader;
  @MockitoBean private AuthRateLimiter rateLimiter;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  @AfterEach
  void forgetCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_answer202WithEmptyObject_when_emailShare() throws Exception {
    given(shareService.share(eq(USER), eq(ID), any())).willReturn(Optional.empty());
    mockMvc
        .perform(
            post(SHARE, ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"ada@example.com\"}"))
        .andExpect(status().isAccepted())
        .andExpect(content().string("{}"));
    verify(shareService).share(eq(USER), eq(ID), any());
  }

  @Test
  void should_answerIdentical202_when_serviceReturnsEmptyForUnknownAddress() throws Exception {
    given(shareService.share(eq(USER), eq(ID), any())).willReturn(Optional.empty());
    String known =
        mockMvc
            .perform(
                post(SHARE, ID)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"ada@example.com\"}"))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String unknown =
        mockMvc
            .perform(
                post(SHARE, ID)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"unknown@example.com\"}"))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(unknown).isEqualTo(known).isEqualTo("{}");
  }

  @Test
  void should_answer201WithLink_when_linkShare() throws Exception {
    Instant expires = Instant.parse("2026-10-21T10:00:00Z");
    given(shareService.share(eq(USER), eq(ID), any()))
        .willReturn(
            Optional.of(
                new RoutineShareLinkResponse(
                    ID, "https://app.reprise.fyi/share/" + TOKEN, expires, true)));
    mockMvc
        .perform(
            post(SHARE, ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"link\":{\"reusable\":true,\"expiresInDays\":7}}"))
        .andExpect(status().isCreated())
        .andExpect(header().doesNotExist("Location"))
        .andExpect(jsonPath("$.id").value(ID.toString()))
        .andExpect(jsonPath("$.url").value("https://app.reprise.fyi/share/" + TOKEN))
        .andExpect(jsonPath("$.expiresAt").value(expires.toString()))
        .andExpect(jsonPath("$.reusable").value(true));
  }

  @Test
  void should_answer400_when_emailMalformed() throws Exception {
    mockMvc
        .perform(
            post(SHARE, ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"invalid\"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(shareService);
  }

  @Test
  void should_answer404WithShareNotAvailable_when_previewDead() throws Exception {
    given(reader.previewById(USER, ID)).willThrow(new ShareNotAvailableException());
    mockMvc
        .perform(get(ONE, ID))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("SHARE_NOT_AVAILABLE"));
  }

  @Test
  void should_answer422_when_acceptingOwnShare() throws Exception {
    given(acceptor.acceptById(USER, ID)).willThrow(new OwnShareAcceptanceException());
    mockMvc
        .perform(post(ONE + "/accept", ID))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("CANNOT_ACCEPT_OWN_SHARE"));
  }

  @Test
  void should_setNoStoreAndNoReferrer_when_previewingByToken() throws Exception {
    TestSecurityContextHolder.clearContext();
    given(reader.previewByToken(TOKEN))
        .willReturn(new SharedRoutinePayload("Upper", null, new SharePerson("Ada"), List.of()));
    mockMvc
        .perform(
            get(TOKEN_ROUTE, TOKEN)
                .with(
                    request -> {
                      request.setRemoteAddr("192.0.2.1");
                      return request;
                    })
                .header("X-Forwarded-For", "192.0.2.2"))
        .andExpect(status().isOk())
        .andExpect(header().stringValues("Cache-Control", "no-store"))
        .andExpect(header().stringValues("Referrer-Policy", "no-referrer"))
        .andExpect(jsonPath("$.routineName").value("Upper"));
    verify(rateLimiter).checkShareToken("192.0.2.1");
  }

  @Test
  void should_keepPrivacyHeaders_when_previewTokenUnavailable() throws Exception {
    TestSecurityContextHolder.clearContext();
    given(reader.previewByToken(TOKEN)).willThrow(new ShareNotAvailableException());
    mockMvc
        .perform(get(TOKEN_ROUTE, TOKEN))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("SHARE_NOT_AVAILABLE"))
        .andExpect(header().stringValues("Cache-Control", "no-store"))
        .andExpect(header().stringValues("Referrer-Policy", "no-referrer"));
  }

  @Test
  void should_keepPrivacyHeaders_when_acceptTokenUnavailable() throws Exception {
    given(acceptor.acceptByToken(USER, TOKEN)).willThrow(new ShareNotAvailableException());
    mockMvc
        .perform(post(TOKEN_ROUTE + "/accept", TOKEN))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("SHARE_NOT_AVAILABLE"))
        .andExpect(header().stringValues("Cache-Control", "no-store"))
        .andExpect(header().stringValues("Referrer-Policy", "no-referrer"));
  }

  @Test
  void should_answer429_when_tokenRateLimited() throws Exception {
    doThrow(new RateLimitedException(30)).when(rateLimiter).checkShareToken(any());
    mockMvc
        .perform(get(TOKEN_ROUTE, TOKEN))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "30"))
        .andExpect(header().stringValues("Cache-Control", "no-store"))
        .andExpect(header().stringValues("Referrer-Policy", "no-referrer"));
    verifyNoInteractions(reader);
  }

  @Test
  void should_answer204_when_declining() throws Exception {
    mockMvc.perform(post(ONE + "/decline", ID)).andExpect(status().isNoContent());
    verify(shareService).decline(USER, ID);
  }

  @Test
  void should_answer204_when_revoking() throws Exception {
    mockMvc.perform(delete(ONE, ID)).andExpect(status().isNoContent());
    verify(shareService).revoke(USER, ID);
  }

  @Test
  void should_answer201WithRoutineLocation_when_acceptingById() throws Exception {
    given(acceptor.acceptById(USER, ID)).willReturn(new AcceptedShareResponse(ID));
    mockMvc
        .perform(post(ONE + "/accept", ID))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/routines/" + ID))
        .andExpect(jsonPath("$.routineId").value(ID.toString()));
  }

  @Test
  void should_setPrivacyHeadersAndRateLimit_when_acceptingByToken() throws Exception {
    given(acceptor.acceptByToken(USER, TOKEN)).willReturn(new AcceptedShareResponse(ID));
    mockMvc
        .perform(post(TOKEN_ROUTE + "/accept", TOKEN))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/routines/" + ID))
        .andExpect(header().stringValues("Cache-Control", "no-store"))
        .andExpect(header().stringValues("Referrer-Policy", "no-referrer"))
        .andExpect(jsonPath("$.routineId").value(ID.toString()));
    verify(rateLimiter).checkShareToken("127.0.0.1");
  }

  @Test
  void should_forwardCursorLimitAndRoutineFilter_when_listing() throws Exception {
    given(shareService.incoming(USER, "next", 12))
        .willReturn(new CursorPage<>(List.of(), null, false));
    given(shareService.outgoing(USER, ID, "next", 12))
        .willReturn(new CursorPage<>(List.of(), null, false));
    mockMvc
        .perform(
            get("/api/v1/routine-shares/incoming").param("cursor", "next").param("limit", "12"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
    mockMvc
        .perform(
            get("/api/v1/routine-shares/outgoing")
                .param("routineId", ID.toString())
                .param("cursor", "next")
                .param("limit", "12"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
    verify(shareService).incoming(USER, "next", 12);
    verify(shareService).outgoing(USER, ID, "next", 12);
  }

  @Test
  void should_forbidOtherPrincipalTypes_when_acceptingByToken() throws Exception {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("token", null, List.of()));
    mockMvc.perform(post(TOKEN_ROUTE + "/accept", TOKEN)).andExpect(status().isForbidden());
    verifyNoInteractions(acceptor);
  }
}
