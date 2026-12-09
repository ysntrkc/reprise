package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exercise.dto.request.UpdateExerciseRequest;
import com.reprise.exercise.dto.request.UpdateExerciseRequest.ClearableField;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.exercise.dto.response.ExerciseResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/**
 * A web slice does not load {@code SecurityConfig} — it is a {@code @Configuration}, not one of the
 * web types the slice includes — so without {@code addFilters = false} these requests would meet
 * Boot's default chain and answer 401 before the controller ran. The principal goes into the holder
 * directly, as {@code UserControllerTest} does.
 */
@WebMvcTest(controllers = ExerciseController.class)
@AutoConfigureMockMvc(addFilters = false)
class ExerciseControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");

  private static final UUID EXERCISE = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ExerciseCatalogService exerciseCatalogService;
  @MockitoBean private ExerciseFilterService exerciseFilterService;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  /** The holder is thread-local and this thread runs every other test in the class. */
  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  private static CursorPage<ExerciseResponse> onePage() {
    return new CursorPage<>(
        List.of(
            new ExerciseResponse(
                EXERCISE,
                "Seated Cable Rows",
                "cable",
                "strength",
                ExerciseKind.STRENGTH,
                "beginner",
                List.of("middle back"),
                List.of("biceps"),
                ExerciseSource.FREE_EXERCISE_DB)),
        "Zm9vYmFy",
        true);
  }

  @Test
  void should_return200AndTheBoundFilters_when_theCatalogueIsSearched() throws Exception {
    // given
    given(exerciseCatalogService.search(any(), any())).willReturn(onePage());

    // when / then
    mockMvc
        .perform(
            get("/api/v1/exercises")
                .param("q", "row")
                .param("equipment", "cable")
                .param("ownedOnly", "true")
                .param("limit", "25"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].name").value("Seated Cable Rows"))
        .andExpect(jsonPath("$.items[0].source").value("FREE_EXERCISE_DB"))
        .andExpect(jsonPath("$.nextCursor").value("Zm9vYmFy"))
        .andExpect(jsonPath("$.hasMore").value(true));

    // and: the caller's own id, taken from the principal and never from a parameter, together with
    // every filter the query string carried. Asserting the page alone would pass just as well if
    // the controller dropped the filters, since the mock answers whatever it is asked.
    verify(exerciseCatalogService)
        .search(USER, new ExerciseSearchCriteria("row", "cable", null, null, null, true, null, 25));
  }

  @Test
  void should_return400AndSearchNothing_when_anUnknownParameterIsSent() throws Exception {
    // given: specification §4.4 — an unrecognised filter must not be ignored. Spring drops an
    // unknown parameter silently, so a misspelt "muscles" would have returned the unfiltered
    // catalogue with a 200 and the client would have shown it as filtered.

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises").param("muscles", "lats"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value(containsString("muscles")));
    verify(exerciseCatalogService, never()).search(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_aKnownParameterIsSentTwice() throws Exception {
    // given: a distinct refusal from the one above — the name is known, so only the repeat branch
    // can answer this request, and taking the first value would be the server guessing which of
    // the two filters the user meant

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises").param("equipment", "cable").param("equipment", "barbell"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value(containsString("equipment")));
    verify(exerciseCatalogService, never()).search(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_theLimitExceedsTheMaximum() throws Exception {
    // given: CursorRequest refuses an oversized page rather than clamping it, and nothing had
    // pinned what a client receives for one — the difference between a 400 that names the limit
    // and a 500 from an unhandled exception is invisible from the constructor's own test

    // when / then
    mockMvc
        .perform(
            get("/api/v1/exercises").param("limit", String.valueOf(CursorRequest.MAX_LIMIT + 1)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(exerciseCatalogService, never()).search(any(), any());
  }

  @Test
  void should_return200AndTheDetail_when_theExerciseIsVisible() throws Exception {
    // given
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willReturn(
            new ExerciseDetailResponse(
                EXERCISE,
                "Seated Cable Rows",
                "pull",
                "beginner",
                "compound",
                "cable",
                "strength",
                ExerciseKind.HOLD,
                List.of("middle back"),
                List.of("biceps"),
                List.of("Sit down on the machine."),
                List.of(),
                ExerciseSource.FREE_EXERCISE_DB,
                null,
                null,
                null,
                null,
                3,
                Instant.parse("2026-08-12T09:00:00Z")));

    // when / then: version is asserted because it is the only place a client learns the value
    // If-Match will require of it later (BR-07)
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Seated Cable Rows"))
        .andExpect(jsonPath("$.instructions[0]").value("Sit down on the machine."))
        .andExpect(jsonPath("$.version").value(3));
  }

  @Test
  void should_return400_when_defaultKindIsMisspelt() throws Exception {
    // Given
    String request = "{\"name\":\"Morning Flow\",\"defaultKind\":\"YOGA\"}";

    // When / Then
    mockMvc
        .perform(post("/api/v1/exercises").contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("The request could not be read"))
        .andExpect(jsonPath("$.traceId").exists());
    verify(exerciseCatalogService, never()).create(any(), any());
  }

  @Test
  void should_serialiseDefaultKind_when_detailIsReturned() throws Exception {
    // Given
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willReturn(
            new ExerciseDetailResponse(
                EXERCISE,
                "Seated Cable Rows",
                "pull",
                "beginner",
                "compound",
                "cable",
                "strength",
                ExerciseKind.HOLD,
                List.of("middle back"),
                List.of("biceps"),
                List.of("Sit down on the machine."),
                List.of(),
                ExerciseSource.FREE_EXERCISE_DB,
                null,
                null,
                null,
                null,
                3,
                Instant.parse("2026-08-12T09:00:00Z")));

    // When / Then
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.defaultKind").value("HOLD"));
  }

  @Test
  void should_serialiseImagePaths_when_detailIsReturned() throws Exception {
    // Given
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willReturn(
            new ExerciseDetailResponse(
                EXERCISE,
                "Barbell Squat",
                "push",
                "beginner",
                "compound",
                "barbell",
                "strength",
                ExerciseKind.STRENGTH,
                List.of("quadriceps"),
                List.of("glutes"),
                List.of("Stand under the bar."),
                List.of("Barbell_Squat/0.jpg", "Barbell_Squat/1.jpg"),
                ExerciseSource.FREE_EXERCISE_DB,
                null,
                null,
                null,
                null,
                3,
                Instant.parse("2026-08-12T09:00:00Z")));

    // When / Then: stored relative names in stored order, never URLs
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.imagePaths[0]").value("Barbell_Squat/0.jpg"))
        .andExpect(jsonPath("$.imagePaths[1]").value("Barbell_Squat/1.jpg"));
  }

  @Test
  void should_carryAttribution_when_theExerciseComesFromWger() throws Exception {
    // given
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willReturn(
            detail(
                ExerciseSource.WGER,
                "CC-BY-SA-4.0",
                "deusinvictus",
                "https://wger.de/exercise/9/view/"));

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.licenseCode").value("CC-BY-SA-4.0"))
        .andExpect(jsonPath("$.licenseAuthor").value("deusinvictus"))
        .andExpect(jsonPath("$.sourceUrl").value("https://wger.de/exercise/9/view/"));
  }

  @Test
  void should_omitAttribution_when_theExerciseIsPublicDomain() throws Exception {
    // given: nulls are left out of the JSON, so the client reads an absent field as null
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willReturn(detail(ExerciseSource.FREE_EXERCISE_DB, null, null, null));

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.licenseCode").doesNotExist())
        .andExpect(jsonPath("$.licenseAuthor").doesNotExist())
        .andExpect(jsonPath("$.sourceUrl").doesNotExist());
  }

  private static ExerciseDetailResponse detail(
      ExerciseSource source, String licenseCode, String licenseAuthor, String sourceUrl) {
    return new ExerciseDetailResponse(
        EXERCISE,
        "Seated Cable Rows",
        "pull",
        "beginner",
        "compound",
        "cable",
        "strength",
        ExerciseKind.HOLD,
        List.of("middle back"),
        List.of("biceps"),
        List.of("Sit down on the machine."),
        List.of(),
        source,
        null,
        licenseCode,
        licenseAuthor,
        sourceUrl,
        3,
        Instant.parse("2026-08-12T09:00:00Z"));
  }

  @Test
  void should_return404_when_theExerciseIsNotVisible() throws Exception {
    // given: absent, tombstoned and another user's row are one answer — a stranger's exercise must
    // not be distinguishable from one that never existed
    given(exerciseCatalogService.get(USER, EXERCISE))
        .willThrow(new ResourceNotFoundException("Exercise not found"));

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises/{id}", EXERCISE))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400_when_theIdIsNotAUuid() throws Exception {
    // given / when / then: a path that cannot name a row is the client's mistake, not a 500
    mockMvc.perform(get("/api/v1/exercises/{id}", "not-a-uuid")).andExpect(status().isBadRequest());
    verify(exerciseCatalogService, never()).get(any(), any());
  }

  @Test
  void should_return403AndReadNothing_when_theCallerIsAnotherPrincipalType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted.
    // The next principal type — the personal API token an MCP client presents — is already planned.
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc
        .perform(get("/api/v1/exercises"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    mockMvc.perform(get("/api/v1/exercises/{id}", EXERCISE)).andExpect(status().isForbidden());
    mockMvc.perform(get("/api/v1/exercises/filters")).andExpect(status().isForbidden());
    verify(exerciseCatalogService, never()).search(any(), any());
    verify(exerciseCatalogService, never()).get(any(), any());
    verify(exerciseFilterService, never()).filters();
  }

  @ParameterizedTest
  @ValueSource(strings = {"primaryMuscles", "secondaryMuscles", "instructions"})
  void should_refuseNullListMembers_when_creating(String field) throws Exception {
    // Given
    String body = "{\"name\":\"Custom lift\",\"" + field + "\":[\"Chest\",null]}";

    // When / Then: refused at the boundary, naming the member, and nothing reaches the service
    mockMvc
        .perform(post("/api/v1/exercises").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.errors[0].field").value(field + "[1]"));
    verify(exerciseCatalogService, never()).create(any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"primaryMuscles", "secondaryMuscles", "instructions"})
  void should_refuseNullListMembers_when_patching(String field) throws Exception {
    // Given
    String body = "{\"" + field + "\":[\"Chest\",null]}";

    // When / Then
    mockMvc
        .perform(
            patch("/api/v1/exercises/{id}", EXERCISE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.errors[0].field").value(field + "[1]"));
    verify(exerciseCatalogService, never()).update(any(), any(), anyInt(), any());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          {}                                                                          | false
          {"primaryMuscles":null,"secondaryMuscles":null,"instructions":null}         | false
          {"primaryMuscles":[],"secondaryMuscles":[],"instructions":[]}               | true
          """)
  void should_preserveOptionalListSemantics_when_patching(String body, boolean clears)
      throws Exception {
    // Given: omitted or null leaves a list alone, [] clears it
    given(exerciseCatalogService.update(any(), any(), anyInt(), any()))
        .willReturn(detail(ExerciseSource.USER, null, null, null));

    // When
    mockMvc
        .perform(
            patch("/api/v1/exercises/{id}", EXERCISE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk());

    // Then
    ArgumentCaptor<UpdateExerciseRequest> request =
        ArgumentCaptor.forClass(UpdateExerciseRequest.class);
    verify(exerciseCatalogService).update(any(), any(), anyInt(), request.capture());
    List<String> expected = clears ? List.of() : null;
    assertThat(request.getValue().primaryMuscles()).isEqualTo(expected);
    assertThat(request.getValue().secondaryMuscles()).isEqualTo(expected);
    assertThat(request.getValue().instructions()).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", ",\"primaryMuscles\":[],\"secondaryMuscles\":[],\"instructions\":[]"})
  void should_acceptEmptyOrOmittedLists_when_creating(String fields) throws Exception {
    // Given
    given(exerciseCatalogService.create(any(), any()))
        .willReturn(detail(ExerciseSource.USER, null, null, null));

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/exercises")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Custom lift\"" + fields + "}"))
        .andExpect(status().isCreated());
  }

  @Test
  void should_nameEquipmentInValidationError_when_patchSetsAndClearsIt() throws Exception {
    // Given
    String body = "{\"equipment\":\"cable\",\"clearFields\":[\"equipment\"]}";

    // When / Then
    mockMvc
        .perform(
            patch("/api/v1/exercises/{id}", EXERCISE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("equipment"));
    verify(exerciseCatalogService, never()).update(any(), any(), anyInt(), any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[\"unknown\"]",
        "[null]",
        "[\"name\"]",
        "[\"defaultKind\"]",
        "[\"primaryMuscles\"]"
      })
  void should_refuseInvalidClearFields_when_patchCannotClearTheMember(String fields)
      throws Exception {
    // Given
    String body = "{\"clearFields\":" + fields + "}";

    // When / Then
    mockMvc
        .perform(
            patch("/api/v1/exercises/{id}", EXERCISE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(exerciseCatalogService, never()).update(any(), any(), anyInt(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"[\"equipment\",\"equipment\"]", "[]"})
  void should_acceptClearFields_when_membersRepeatOrListIsEmpty(String fields) throws Exception {
    // Given
    given(exerciseCatalogService.update(any(), any(), anyInt(), any()))
        .willReturn(detail(ExerciseSource.USER, null, null, null));

    // When / Then
    mockMvc
        .perform(
            patch("/api/v1/exercises/{id}", EXERCISE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clearFields\":" + fields + "}"))
        .andExpect(status().isOk());
    ArgumentCaptor<UpdateExerciseRequest> request =
        ArgumentCaptor.forClass(UpdateExerciseRequest.class);
    verify(exerciseCatalogService)
        .update(
            org.mockito.ArgumentMatchers.eq(USER),
            org.mockito.ArgumentMatchers.eq(EXERCISE),
            org.mockito.ArgumentMatchers.eq(0),
            request.capture());
    if (fields.equals("[]")) {
      assertThat(request.getValue().clearFields()).isEmpty();
    } else {
      assertThat(request.getValue().clearFields()).containsExactly(ClearableField.EQUIPMENT);
    }
  }
}
