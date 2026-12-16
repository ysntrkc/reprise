package com.reprise.symptom;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.apitoken.ApiScope;
import com.reprise.apitoken.ApiTokenAuthenticator;
import com.reprise.common.dto.CursorPage;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.oauth.OAuthAccessTokenAuthenticator;
import com.reprise.security.ApiTokenAuthentication;
import com.reprise.security.CurrentUser;
import com.reprise.security.FeatureProperties;
import com.reprise.security.JwtService;
import com.reprise.security.TokenRouteScopes;
import com.reprise.user.Role;
import com.reprise.user.UserRepository;

@WebMvcTest(
    controllers = SymptomController.class,
    properties = "app.features.mcp-write-tools=true",
    includeFilters =
        @Filter(
            type = FilterType.REGEX,
            pattern = {
              "com\\.reprise\\.config\\.SecurityConfig",
              "com\\.reprise\\.exception\\.SecurityProblemResponses"
            }))
@Import(TokenRouteScopes.class)
@EnableConfigurationProperties(FeatureProperties.class)
class SymptomControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");
  private static final Instant NOW = Instant.parse("2026-10-04T12:00:00Z");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private SymptomService service;
  @MockitoBean private SymptomRestWriter writer;
  @MockitoBean private JwtService jwtService;
  @MockitoBean private UserRepository users;
  @MockitoBean private ApiTokenAuthenticator tokens;
  @MockitoBean private OAuthAccessTokenAuthenticator oauth;
  @MockitoBean private Clock clock;

  @BeforeEach
  void signIn() {
    given(clock.instant()).willReturn(NOW);
    given(clock.getZone()).willReturn(ZoneOffset.UTC);
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_passTheRangeAndPageAndForbidStorage_when_listingEntries() throws Exception {
    // Given
    LocalDate from = LocalDate.parse("2026-09-01");
    LocalDate to = LocalDate.parse("2026-09-30");
    given(service.listEntries(USER, from, to, null, null, "c1", 10))
        .willReturn(new CursorPage<>(List.of(entry()), null, false));

    // When/Then
    mockMvc
        .perform(
            get("/api/v1/symptoms")
                .param("from", "2026-09-01")
                .param("to", "2026-09-30")
                .param("cursor", "c1")
                .param("limit", "10"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.items[0].id").value(ID.toString()))
        .andExpect(jsonPath("$.items[0].description").value("ache"))
        .andExpect(jsonPath("$.items[0].issueId").doesNotExist());
  }

  @Test
  void should_passRegionAndSeverity_when_listingFilteredEntries() throws Exception {
    given(service.listEntries(USER, null, null, "KNEE_LEFT", (short) 3, null, 0))
        .willReturn(new CursorPage<>(List.of(entry()), null, false));
    mockMvc
        .perform(get("/api/v1/symptoms").param("bodyRegion", "KNEE_LEFT").param("minSeverity", "3"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.items[0].id").value(ID.toString()));
  }

  @Test
  void should_return400WithNoStore_when_regionIsInvalid() throws Exception {
    mockMvc
        .perform(get("/api/v1/symptoms").param("bodyRegion", "KNEE"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(service);
  }

  @Test
  void should_return400WithNoStore_when_severityIsInvalid() throws Exception {
    mockMvc
        .perform(get("/api/v1/symptoms").param("minSeverity", "11"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(service);
  }

  @Test
  void should_return400WithoutCallingTheService_when_anUnknownParameterIsSent() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get("/api/v1/symptoms").param("region", "KNEE_LEFT"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(service);
  }

  @Test
  void should_return400_when_theRangeIsInverted() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get("/api/v1/symptoms").param("from", "2026-09-30").param("to", "2026-09-01"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }

  @Test
  void should_return404WithNoStore_when_theEntryIsNotTheCallers() throws Exception {
    // Given
    given(service.getEntry(USER, ID))
        .willThrow(new ResourceNotFoundException("Symptom entry not found"));

    // When/Then
    mockMvc
        .perform(get("/api/v1/symptoms/{id}", ID))
        .andExpect(status().isNotFound())
        .andExpect(header().string("Cache-Control", "no-store"));
  }

  @Test
  void should_refuseADateRange_when_listingIssues() throws Exception {
    // Given/When/Then: the issue list takes cursor and limit only
    mockMvc
        .perform(get("/api/v1/symptom-issues").param("from", "2026-09-01"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }

  @Test
  void should_passThePage_when_listingIssues() throws Exception {
    // Given
    given(service.listIssues(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
        .willReturn(
            new CursorPage<>(
                List.of(
                    new SymptomIssueResponse(
                        ID, "Left knee", "KNEE_LEFT", LocalDate.parse("2026-09-20"), null, 1, NOW)),
                null,
                false));

    // When/Then
    mockMvc
        .perform(get("/api/v1/symptom-issues").param("limit", "200"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.items[0].title").value("Left knee"))
        .andExpect(jsonPath("$.items[0].resolvedOn").doesNotExist());
  }

  @Test
  void should_returnTheUpdatedEntry_when_patchProvidesTheVersion() throws Exception {
    // Given
    given(writer.patch(eq(USER), eq(ID), eq(0), any())).willReturn(entry());

    // When/Then
    mockMvc
        .perform(entryPatch().header("If-Match", 0))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.severity").value(4));
  }

  @Test
  void should_return400_when_patchOmitsIfMatch() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(entryPatch())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verifyNoInteractions(writer);
  }

  @Test
  void should_returnServerVersion_when_patchIsStale() throws Exception {
    // Given
    given(writer.patch(eq(USER), eq(ID), eq(0), any()))
        .willThrow(new VersionConflictException("Symptom version changed", 1));

    // When/Then
    mockMvc
        .perform(entryPatch().header("If-Match", 0))
        .andExpect(status().isConflict())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.serverVersion").value(1));
  }

  @Test
  void should_return400_when_deleteOmitsIfMatch() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(delete("/api/v1/symptoms/{id}", ID))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verifyNoInteractions(writer);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PATCH", "DELETE"})
  void should_denyTheWrite_when_theTokenOnlyHasSymptomsRead(String method) throws Exception {
    // Given/When/Then
    mockMvc
        .perform(tokenWrite(method, ApiScope.SYMPTOMS_READ))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    verifyNoInteractions(writer);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PATCH", "DELETE"})
  void should_allowTheWrite_when_theTokenOnlyHasSymptomsWrite(String method) throws Exception {
    // Given
    given(writer.patch(eq(USER), eq(ID), eq(0), any())).willReturn(entry());

    // When/Then
    mockMvc
        .perform(tokenWrite(method, ApiScope.SYMPTOMS_WRITE))
        .andExpect(status().is(method.equals("PATCH") ? 200 : 204));
  }

  private static MockHttpServletRequestBuilder tokenWrite(String method, ApiScope scope) {
    var token =
        new ApiTokenAuthentication(
            new CurrentUser(USER, "ada@example.com", Role.USER), ID, Set.of(scope), null);
    var request = method.equals("PATCH") ? entryPatch() : delete("/api/v1/symptoms/{id}", ID);
    return request.with(authentication(token)).header("If-Match", 0);
  }

  private static MockHttpServletRequestBuilder entryPatch() {
    return patch("/api/v1/symptoms/{id}", ID)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"severity\":4}");
  }

  private static SymptomEntryResponse entry() {
    return new SymptomEntryResponse(
        ID,
        LocalDate.parse("2026-09-15"),
        "KNEE_LEFT",
        (short) 4,
        "ache",
        null,
        null,
        null,
        null,
        1,
        NOW);
  }

  @Test
  void should_return201WithLocationAndNoStore_when_creatingAnEntry() throws Exception {
    // Given
    given(writer.create(eq(USER), any())).willReturn(entry());

    // When/Then
    mockMvc
        .perform(
            post("/api/v1/symptoms")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"occurredOn\":\"2026-09-15\",\"bodyRegion\":\"KNEE_LEFT\",\"severity\":4}"
                        .formatted(ID)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/symptoms/" + ID))
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.severity").value(4));
  }

  @Test
  void should_return400WithoutCallingTheService_when_theIdIsMissing() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            post("/api/v1/symptoms")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"occurredOn\":\"2026-09-15\",\"bodyRegion\":\"KNEE_LEFT\",\"severity\":4}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("id"));
    verify(writer, never()).create(any(), any());
  }
}
