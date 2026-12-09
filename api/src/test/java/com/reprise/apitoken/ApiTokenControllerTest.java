package com.reprise.apitoken;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.security.FeatureProperties;
import com.reprise.security.JwtCredentialStamp;
import com.reprise.user.Role;

/**
 * Controller-slice tests for {@link ApiTokenController}.
 *
 * <p>Verifies request validation, JWT-style principal requirement, delegation to {@link
 * ApiTokenService}, one-time credential exposure on creation, prefix display in listing, and HTTP
 * status / problem document translation.
 */
@WebMvcTest(controllers = ApiTokenController.class)
@AutoConfigureMockMvc(addFilters = false)
class ApiTokenControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final long STAMP = 1788264000123456L;
  private static final Instant NOW = Instant.parse("2026-09-07T09:00:00Z");

  private static final String API_TOKENS = "/api/v1/api-tokens";
  private static final String ONE_TOKEN = "/api/v1/api-tokens/{id}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ApiTokenService service;
  @MockitoBean private FeatureProperties features;

  @BeforeEach
  void signIn() {
    var authentication =
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of());
    authentication.setDetails(new JwtCredentialStamp(STAMP));
    TestSecurityContextHolder.setAuthentication(authentication);
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_return201WithLocationAndToken_when_tokenIsCreated() throws Exception {
    // given
    UUID id = UuidV7.generate();
    ApiToken row = new ApiToken();
    row.setId(id);
    row.setUserId(USER);
    row.setName("Claude Desktop");
    row.setTokenPrefix("ab12cd34");
    row.setScopes(Set.of(ApiScope.SESSIONS_READ, ApiScope.ANALYTICS_READ));
    ReflectionTestUtils.setField(row, "createdAt", NOW);
    row.setExpiresAt(NOW.plus(90, ChronoUnit.DAYS));
    String raw = "rpr_live_rawsecret123456789012345678901234567890123";

    given(
            service.create(
                eq(USER),
                eq(STAMP),
                eq("Claude Desktop"),
                eq(Set.of(ApiScope.SESSIONS_READ, ApiScope.ANALYTICS_READ)),
                eq(90)))
        .willReturn(new CreatedToken(row, raw));

    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Claude Desktop\",\"scopes\":[\"sessions:read\",\"analytics:read\"],\"expiresInDays\":90}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/api-tokens/" + id))
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.name").value("Claude Desktop"))
        .andExpect(jsonPath("$.token").value(raw))
        .andExpect(jsonPath("$.tokenPrefix").value("rpr_live_ab12cd34…"))
        .andExpect(jsonPath("$.scopes[0]").value("analytics:read"))
        .andExpect(jsonPath("$.scopes[1]").value("sessions:read"))
        .andExpect(jsonPath("$.createdAt").value(NOW.toString()))
        .andExpect(jsonPath("$.expiresAt").value(NOW.plus(90, ChronoUnit.DAYS).toString()));
  }

  @Test
  void should_return403_when_theCredentialStampIsMissing() throws Exception {
    // given
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Assistant\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isForbidden());
    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return200WithLiveTokensWithoutTokenSecret_when_listing() throws Exception {
    // given
    UUID id = UuidV7.generate();
    ApiToken row = new ApiToken();
    row.setId(id);
    row.setUserId(USER);
    row.setName("Claude Desktop");
    row.setTokenPrefix("ab12cd34");
    row.setScopes(Set.of(ApiScope.SESSIONS_READ));
    ReflectionTestUtils.setField(row, "createdAt", NOW);
    row.setExpiresAt(NOW.plus(90, ChronoUnit.DAYS));
    row.setLastUsedAt(NOW.plus(1, ChronoUnit.HOURS));

    given(service.list(USER)).willReturn(List.of(row));

    // when / then
    mockMvc
        .perform(get(API_TOKENS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(id.toString()))
        .andExpect(jsonPath("$[0].name").value("Claude Desktop"))
        .andExpect(jsonPath("$[0].tokenPrefix").value("rpr_live_ab12cd34…"))
        .andExpect(jsonPath("$[0].scopes[0]").value("sessions:read"))
        .andExpect(jsonPath("$[0].createdAt").value(NOW.toString()))
        .andExpect(jsonPath("$[0].expiresAt").value(NOW.plus(90, ChronoUnit.DAYS).toString()))
        .andExpect(jsonPath("$[0].lastUsedAt").value(NOW.plus(1, ChronoUnit.HOURS).toString()))
        .andExpect(jsonPath("$[0].token").doesNotExist());
  }

  @Test
  void should_return204_when_revokingToken() throws Exception {
    // given
    UUID id = UuidV7.generate();

    // when / then
    mockMvc.perform(delete(ONE_TOKEN, id)).andExpect(status().isNoContent());

    verify(service).revoke(USER, id);
  }

  @Test
  void should_return404_when_tokenNotFoundOrBelongsToAnotherUser() throws Exception {
    // given
    UUID id = UuidV7.generate();
    willThrow(new ResourceNotFoundException("API token not found")).given(service).revoke(USER, id);

    // when / then
    mockMvc
        .perform(delete(ONE_TOKEN, id))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400_when_theNameIsBlank() throws Exception {
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"   \",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return400_when_theNameExceeds80Characters() throws Exception {
    // given
    String longName = "a".repeat(81);
    given(service.create(any(), anyLong(), any(), any(), any()))
        .willThrow(new InvalidRequestException("API token name must have 1 to 80 characters"));

    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + longName + "\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return400_when_scopesIsEmpty() throws Exception {
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Assistant\",\"scopes\":[]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return400_when_expiresInDaysIsZero() throws Exception {
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Assistant\",\"scopes\":[\"sessions:read\"],\"expiresInDays\":0}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return400_when_expiresInDaysIs366() throws Exception {
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Assistant\",\"scopes\":[\"sessions:read\"],\"expiresInDays\":366}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_return400_when_anUnknownScopeIsRequested() throws Exception {
    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Assistant\",\"scopes\":[\"unknown:scope\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verify(service, never()).create(any(), anyLong(), any(), any(), any());
  }

  @Test
  void should_acceptRequestWithoutExpiresInDays_when_creatingToken() throws Exception {
    // given
    UUID id = UuidV7.generate();
    ApiToken row = new ApiToken();
    row.setId(id);
    row.setUserId(USER);
    row.setName("Assistant");
    row.setTokenPrefix("ab12cd34");
    row.setScopes(Set.of(ApiScope.SESSIONS_READ));
    ReflectionTestUtils.setField(row, "createdAt", NOW);
    row.setExpiresAt(NOW.plus(90, ChronoUnit.DAYS));
    String raw = "rpr_live_rawsecret123456789012345678901234567890123";

    given(
            service.create(
                eq(USER), eq(STAMP), eq("Assistant"), eq(Set.of(ApiScope.SESSIONS_READ)), eq(null)))
        .willReturn(new CreatedToken(row, raw));

    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Assistant\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/api-tokens/" + id))
        .andExpect(jsonPath("$.id").value(id.toString()));

    verify(service)
        .create(eq(USER), eq(STAMP), eq("Assistant"), eq(Set.of(ApiScope.SESSIONS_READ)), eq(null));
  }

  @Test
  void should_acceptAName_when_itIsEightyCharactersAfterTrimming() throws Exception {
    // given
    String untrimmedName = " " + "a".repeat(80) + " ";
    UUID id = UuidV7.generate();
    ApiToken row = new ApiToken();
    row.setId(id);
    row.setUserId(USER);
    row.setName("a".repeat(80));
    row.setTokenPrefix("ab12cd34");
    row.setScopes(Set.of(ApiScope.SESSIONS_READ));
    ReflectionTestUtils.setField(row, "createdAt", NOW);
    row.setExpiresAt(NOW.plus(90, ChronoUnit.DAYS));
    String raw = "rpr_live_rawsecret123456789012345678901234567890123";

    given(
            service.create(
                eq(USER),
                eq(STAMP),
                eq(untrimmedName),
                eq(Set.of(ApiScope.SESSIONS_READ)),
                eq(null)))
        .willReturn(new CreatedToken(row, raw));

    // when / then
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + untrimmedName + "\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/api-tokens/" + id))
        .andExpect(jsonPath("$.id").value(id.toString()));

    verify(service)
        .create(
            eq(USER), eq(STAMP), eq(untrimmedName), eq(Set.of(ApiScope.SESSIONS_READ)), eq(null));
  }

  @Test
  void should_return403AndDoNothing_when_theCallerIsUnauthenticated() throws Exception {
    // given: no principal at all, matching PlaceControllerTest — CurrentUser.require answers 403
    TestSecurityContextHolder.clearContext();

    // when / then
    mockMvc.perform(get(API_TOKENS)).andExpect(status().isForbidden());
    mockMvc
        .perform(
            post(API_TOKENS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Assistant\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isForbidden());
    mockMvc.perform(delete(ONE_TOKEN, UuidV7.generate())).andExpect(status().isForbidden());

    verify(service, never()).list(any());
    verify(service, never()).create(any(), anyLong(), any(), any(), any());
    verify(service, never()).revoke(any(), any());
  }
}
