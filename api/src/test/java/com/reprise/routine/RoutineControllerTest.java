package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.user.Role;

/**
 * A web slice does not load {@code SecurityConfig} — it is a {@code @Configuration}, not one of the
 * web types the slice includes — so without {@code addFilters = false} these requests would meet
 * Boot's default chain and answer 401 before the controller ran. The principal goes into the holder
 * directly, as {@code ExerciseControllerTest} does.
 *
 * <p>A {@code @MockitoBean} service returns a stub, so nothing here proves a service-layer rule —
 * that is what {@code RoutineServiceCreateTest} and its siblings are for. This class stays to
 * transport concerns: routing, status codes, header wiring and strict query-parameter binding.
 */
@WebMvcTest(controllers = RoutineController.class)
@AutoConfigureMockMvc(addFilters = false)
class RoutineControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final String ROUTINES = "/api/v1/routines";
  private static final String ONE_ROUTINE = "/api/v1/routines/{id}";
  private static final String DUPLICATE_ROUTINE = "/api/v1/routines/{id}/duplicate";
  private static final String FROM_SESSION = "/api/v1/routines/from-session/{sessionId}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private RoutineService routineService;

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

  private static RoutineDetailResponse detail(UUID id, List<RoutineExerciseResponse> exercises) {
    return new RoutineDetailResponse(
        id,
        "Push Day",
        "Chest and triceps",
        UuidV7.generate(),
        false,
        null,
        0,
        Instant.parse("2026-08-12T09:00:00Z"),
        exercises,
        null);
  }

  private static RoutineExerciseResponse exercise(UUID id, String customName, int orderIndex) {
    return new RoutineExerciseResponse(
        id,
        null,
        customName,
        (short) orderIndex,
        RoutineExerciseKind.STRENGTH,
        null,
        false,
        null,
        null,
        null,
        45,
        null,
        null,
        null,
        null);
  }

  @Test
  void should_return201WithLocationAndBody_when_creatingARoutine() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(routineService.create(eq(USER), any(), isNull())).willReturn(detail(id, List.of()));

    // when / then
    mockMvc
        .perform(
            post(ROUTINES)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"name\":\"Push Day\",\"placeId\":\"%s\"}"
                        .formatted(id, UuidV7.generate())))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", ROUTINES + "/" + id))
        .andExpect(jsonPath("$.name").value("Push Day"));
  }

  /**
   * The gap this branch's own review named: {@code RoutineExerciseFields} carries no length bound;
   * without it, an over-long value reaches {@code varchar(160)} and fails there — measured as a 409
   * {@code DUPLICATE_RESOURCE}, not the 500 it looks like it should be ({@code
   * RoutineExerciseFields}'s javadoc has the mechanism). Either way it is not the 400 the sibling
   * {@code name} field gives when it is over-long. Proving the bound needs a real 400, not a mocked
   * one: a {@code @MockitoBean} service that is never called says nothing about whether
   * {@code @Valid} actually cascaded into the list element, only that nobody stubbed the happy
   * path.
   */
  @Test
  void should_return400AndCreateNothing_when_aNestedCustomNameIsOverLong() throws Exception {
    // given: customName maps to varchar(160)
    String tooLong = "x".repeat(161);
    String body =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"customName\":\"%s\",\"orderIndex\":0}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), tooLong);

    // when / then
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].customName"));
    verify(routineService, never()).create(any(), any(), isNull());
  }

  /**
   * {@code targetSets} feeds {@code new ArrayList<>(count)} on the from-routine draft path ({@code
   * SessionDraftFactory}), and a negative arrives there as {@code IllegalArgumentException: Illegal
   * Capacity} — a 500 on a different route, not the 400 the sibling {@code customName} bound gives.
   * Proving the bound needs a real 400, not a mocked one, for the same reason the nested {@code
   * customName} test above does.
   */
  @Test
  void should_return400AndCreateNothing_when_targetSetsIsNegative() throws Exception {
    // given: the DTO bound is the primary gate; chk_routine_exercises_target_sets is only the
    // second layer
    String body =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,\"targetSets\":-1}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), UuidV7.generate());

    // when / then
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetSets"));
    verify(routineService, never()).create(any(), any(), isNull());
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -5})
  void should_return400AndCreateNothing_when_targetDurationIsNotPositive(int targetDurationSeconds)
      throws Exception {
    // given: routine_exercises permits only positive duration targets
    String body =
        ("{\"id\":\"%s\",\"name\":\"Timed work\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,\"targetDurationSeconds\":%d}]}")
            .formatted(
                UuidV7.generate(), UuidV7.generate(), UuidV7.generate(), targetDurationSeconds);

    // when / then
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetDurationSeconds"));
    verify(routineService, never()).create(any(), any(), isNull());
  }

  /**
   * The upper twin of {@link #should_return400AndCreateNothing_when_targetSetsIsNegative}: without
   * an upper bound, {@code SessionDraftFactory} composed exactly {@code targetSets} sets with no
   * cap of its own, so a routine with {@code targetSets: 500} drafted a session the API could
   * create but could never replace — {@code SessionExerciseFields.sets} refuses more than {@code
   * ExerciseSetFields.MAX_SETS_PER_EXERCISE} sets on {@code PUT /workout-sessions/{id}}.
   */
  @Test
  void should_return400AndCreateNothing_when_targetSetsExceedsTheMaxSetsPerExercise()
      throws Exception {
    // given: one more than a session exercise may ever carry
    int tooMany = ExerciseSetFields.MAX_SETS_PER_EXERCISE + 1;
    String body =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,\"targetSets\":%d}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), UuidV7.generate(), tooMany);

    // when / then
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetSets"));
    verify(routineService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return200AndTheBoundCriteria_when_theListIsSearched() throws Exception {
    // given
    CursorPage<RoutineSummaryResponse> page =
        new CursorPage<>(
            List.of(
                new RoutineSummaryResponse(
                    ROUTINE,
                    "Push Day",
                    UuidV7.generate(),
                    false,
                    2,
                    0,
                    Instant.parse("2026-08-12T09:00:00Z"))),
            "Zm9vYmFy",
            true);
    given(routineService.list(any(), any())).willReturn(page);

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("includeArchived", "true").param("limit", "25"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].name").value("Push Day"))
        .andExpect(jsonPath("$.nextCursor").value("Zm9vYmFy"))
        .andExpect(jsonPath("$.hasMore").value(true));

    // and: the caller's own id, taken from the principal and never from a parameter, together with
    // every filter the query string carried
    verify(routineService).list(USER, new RoutineSearchCriteria(true, null, 25));
  }

  @Test
  void should_return400AndSearchNothing_when_anUnknownParameterIsSent() throws Exception {
    // given: a client that misspelt "includeArchived" must not be shown the unfiltered list as
    // though it had been filtered — Spring drops an unknown @RequestParam silently

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("includeArchive", "true"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(routineService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_aKnownParameterIsSentTwice() throws Exception {
    // given: taking the first value would be the server guessing which of the two the client meant

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("includeArchived", "true").param("includeArchived", "false"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(routineService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_includeArchivedIsNotStrictlyTrueOrFalse()
      throws Exception {
    // given: Boolean.parseBoolean would silently answer false to "yes" and serve the unfiltered
    // list as though it had been filtered

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("includeArchived", "yes"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(routineService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_theLimitExceedsTheMaximum() throws Exception {
    // given: CursorRequest refuses an oversized page rather than clamping it — the routine mirror
    // of ExerciseControllerTest's own limit test, unproven here until now

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("limit", String.valueOf(CursorRequest.MAX_LIMIT + 1)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(routineService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_theLimitIsNotANumber() throws Exception {
    // given / when / then: QueryParameterValidation.limit parses the raw string itself, and a
    // non-numeric value must not reach CursorRequest at all

    // when / then
    mockMvc
        .perform(get(ROUTINES).param("limit", "abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(routineService, never()).list(any(), any());
  }

  @Test
  void should_return200AndTheExercisesInOrder_when_aRoutineIsRead() throws Exception {
    // given: two entries, stubbed in a specific order — this fails if the controller or its
    // serialisation silently re-sorted them
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    given(routineService.get(USER, ROUTINE))
        .willReturn(
            detail(ROUTINE, List.of(exercise(first, "Sled Push", 0), exercise(second, "Row", 1))));

    // when / then
    mockMvc
        .perform(get(ONE_ROUTINE, ROUTINE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"))
        .andExpect(jsonPath("$.exercises[0].targetDurationSeconds").value(45))
        .andExpect(jsonPath("$.exercises[1].customName").value("Row"));
  }

  @Test
  void should_return404_when_theRoutineIsNotVisible() throws Exception {
    // given: absent, tombstoned and another user's routine are one answer
    given(routineService.get(USER, ROUTINE))
        .willThrow(new ResourceNotFoundException("Routine not found"));

    // when / then
    mockMvc
        .perform(get(ONE_ROUTINE, ROUTINE))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return200_when_replacingARoutine() throws Exception {
    // given
    given(routineService.replace(eq(USER), eq(ROUTINE), eq(0), any(), isNull()))
        .willReturn(detail(ROUTINE, List.of()));

    // when / then
    mockMvc
        .perform(
            put(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Push Day II\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Push Day"));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnReplace() throws Exception {
    // given / when / then: BR-07 makes If-Match mandatory on every conditional write
    mockMvc
        .perform(
            put(ONE_ROUTINE, ROUTINE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Push Day II\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(routineService, never()).replace(any(), any(), any(Integer.class), any(), isNull());
  }

  /**
   * Proves {@code @Valid} on the controller's own {@code replace} method, not on {@code
   * ReplaceRoutineRequest} — {@code ReplaceRoutineRequestTest} already proves the record's
   * {@code @NotBlank} fires against the same body when validated directly. A body that a
   * mocked-service test would happily forward is what makes this a controller test rather than a
   * duplicate of that one. **Verified by mutation**: with {@code @Valid} removed from {@code
   * RoutineController.replace}, this test alone turns red — measured as a 200 with an empty body,
   * not the 500 a stricter guess would have expected, because {@code replace} returns the mock's
   * (unstubbed, null) result directly and nothing in the controller dereferences it. Every other
   * test in the class stays green.
   */
  @Test
  void should_return400AndReplaceNothing_when_theNameIsBlank() throws Exception {
    // given: ReplaceRoutineRequest.name is @NotBlank — a client-sent blank name must never reach
    // the routine, the way it never reaches a routine created by POST

    // when / then
    mockMvc
        .perform(
            put(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    verify(routineService, never()).replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return200_when_patchingARoutine() throws Exception {
    // given
    given(routineService.patch(eq(USER), eq(ROUTINE), eq(0), any()))
        .willReturn(detail(ROUTINE, List.of()));

    // when / then
    mockMvc
        .perform(
            patch(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Push Day"));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnPatch() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            patch(ONE_ROUTINE, ROUTINE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(routineService, never()).patch(any(), any(), any(Integer.class), any());
  }

  /**
   * The gap Important 1 of the review found: neither the create-path cascade test above nor this
   * class's happy-path PATCH test (which sends only {@code archived}) exercises {@code
   * PatchRoutineRequest}'s own {@code @Size}/{@code @Pattern} bound on {@code name} through the
   * controller — {@code PatchRoutineRequestTest} proves the record rejects a blank name, but a
   * {@code @MockitoBean} service says nothing about whether {@code RoutineController.patch} still
   * binds with {@code @Valid}. **Verified by mutation**: with {@code @Valid} removed from {@code
   * RoutineController.patch}, this test alone turns red — measured as a 200 with an empty body, for
   * the same reason {@code replace}'s equivalent mutation does: an unstubbed mock's null result is
   * returned directly, with nothing to dereference it into a 500. Every other test in the class
   * stays green.
   */
  @Test
  void should_return400AndPatchNothing_when_theNameIsBlank() throws Exception {
    // given: unlike ReplaceRoutineRequest, PatchRoutineRequest.name is not @NotBlank — null means
    // "leave alone" — but a client that explicitly names an empty string is asking to store one,
    // and routines.name has no non-empty CHECK to catch it at the database

    // when / then
    mockMvc
        .perform(
            patch(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    verify(routineService, never()).patch(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_return204_when_deletingARoutine() throws Exception {
    // when / then
    mockMvc
        .perform(delete(ONE_ROUTINE, ROUTINE).header("If-Match", "0"))
        .andExpect(status().isNoContent());
    verify(routineService).delete(USER, ROUTINE, 0);
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnDelete() throws Exception {
    // given / when / then
    mockMvc
        .perform(delete(ONE_ROUTINE, ROUTINE))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(routineService, never()).delete(any(), any(), any(Integer.class));
  }

  @Test
  void should_return201WithLocationOfTheCopy_when_duplicatingARoutine() throws Exception {
    // given: no If-Match — duplicate creates rather than modifies
    UUID copyId = UuidV7.generate();
    given(routineService.duplicate(USER, ROUTINE)).willReturn(detail(copyId, List.of()));

    // when / then
    mockMvc
        .perform(post(DUPLICATE_ROUTINE, ROUTINE))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", ROUTINES + "/" + copyId));
  }

  @Test
  void should_return403AndDoNothing_when_theCallerIsAnotherPrincipalType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc.perform(get(ROUTINES)).andExpect(status().isForbidden());
    mockMvc.perform(get(ONE_ROUTINE, ROUTINE)).andExpect(status().isForbidden());
    verify(routineService, never()).list(any(), any());
    verify(routineService, never()).get(any(), any());
  }

  @Test
  void should_return201WithLocationAndBody_when_draftingARoutineFromASession() throws Exception {
    // given: no If-Match — this creates a routine rather than modifying the session
    UUID id = UuidV7.generate();
    given(routineService.draftFromSession(eq(USER), eq(SESSION), any(), eq(false)))
        .willReturn(detail(id, List.of()));

    // when
    mockMvc
        .perform(
            post(FROM_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Push Day\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", ROUTINES + "/" + id))
        .andExpect(jsonPath("$.name").value("Push Day"));

    // then: the posted name reaches the service — detail()'s "Push Day" is a fixture value the
    // stubbed service returns regardless, so the jsonPath assertion above only proves the response
    // serialises; this proves the request body was the thing that carried it
    ArgumentCaptor<DraftRoutineRequest> captor = ArgumentCaptor.forClass(DraftRoutineRequest.class);
    verify(routineService).draftFromSession(eq(USER), eq(SESSION), captor.capture(), eq(false));
    assertThat(captor.getValue().name()).isEqualTo("Push Day");
  }

  @Test
  void should_answer200WithoutLocation_when_fromSessionIsADryRun() throws Exception {
    // Given
    given(routineService.draftFromSession(eq(USER), eq(SESSION), any(), eq(true)))
        .willReturn(detail(UuidV7.generate(), List.of()));

    // When / Then
    mockMvc
        .perform(
            post(FROM_SESSION + "?dryRun=true", SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"));
    verify(routineService).draftFromSession(eq(USER), eq(SESSION), any(), eq(true));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "?dryRun=TRUE",
        "?dryRun=yes",
        "?dryRun=",
        "?dryrun=true",
        "?dryRun=true&dryRun=true"
      })
  void should_refuseWithoutWriting_when_fromSessionDryRunIsNotALiteral(String query)
      throws Exception {
    // When / Then
    mockMvc
        .perform(
            post(FROM_SESSION + query, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest());
    verify(routineService, never()).draftFromSession(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_passTheBodyIdThrough_when_fromSessionNamesAnId() throws Exception {
    // Given
    UUID id = UUID.fromString("0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a99");
    given(routineService.draftFromSession(eq(USER), eq(SESSION), any(), eq(false)))
        .willReturn(detail(id, List.of()));

    // When
    mockMvc
        .perform(
            post(FROM_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"" + id + "\"}"))
        .andExpect(status().isCreated());

    // Then
    ArgumentCaptor<DraftRoutineRequest> captor = ArgumentCaptor.forClass(DraftRoutineRequest.class);
    verify(routineService).draftFromSession(eq(USER), eq(SESSION), captor.capture(), eq(false));
    assertThat(captor.getValue().id()).isEqualTo(id);
  }

  @Test
  void should_return400_when_thePathIsNotAUuid() throws Exception {
    // given / when / then: a path that cannot name a row is the client's mistake, not a 500
    mockMvc.perform(post(FROM_SESSION, "not-a-uuid")).andExpect(status().isBadRequest());
    verify(routineService, never()).draftFromSession(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_return400AndDraftNothing_when_theNameIsBlank() throws Exception {
    // given: DraftRoutineRequest.name is not @NotBlank — null falls through to the derivation
    // chain, but a client that explicitly sends an empty string is asking to store one

    // when / then
    mockMvc
        .perform(
            post(FROM_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    verify(routineService, never()).draftFromSession(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_return400AndDraftNothing_when_theNameIsOverLong() throws Exception {
    // given: routines.name is varchar(120)
    String tooLong = "x".repeat(121);

    // when / then
    mockMvc
        .perform(
            post(FROM_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"%s\"}".formatted(tooLong)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    verify(routineService, never()).draftFromSession(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_return201_when_theBodyIsAbsent() throws Exception {
    // given: both DraftRoutineRequest fields are optional, and so is the body itself
    given(routineService.draftFromSession(eq(USER), eq(SESSION), any(), eq(false)))
        .willReturn(detail(UuidV7.generate(), List.of()));

    // when / then
    mockMvc.perform(post(FROM_SESSION, SESSION)).andExpect(status().isCreated());
  }

  @Test
  void should_return403AndDoNothing_when_draftingWithAnotherPrincipalType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc.perform(post(FROM_SESSION, SESSION)).andExpect(status().isForbidden());
    verify(routineService, never()).draftFromSession(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_return400AndCreateNothing_when_targetRestSecondsIsNegative() throws Exception {
    // Given
    String body =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,"
                + "\"targetRestSeconds\":-1}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), UuidV7.generate());

    // When / Then
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetRestSeconds"));
    verify(routineService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_targetRestSecondsIsNegative() throws Exception {
    // Given
    String body =
        ("{\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,"
                + "\"targetRestSeconds\":-1}]}")
            .formatted(UuidV7.generate(), UuidV7.generate());

    // When / Then
    mockMvc
        .perform(
            put(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetRestSeconds"));
    verify(routineService, never()).replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_createAndKeepTheZeros_when_targetRestSecondsAndTargetSetsAreZero() throws Exception {
    // Given
    UUID id = UuidV7.generate();
    given(routineService.create(eq(USER), any(), isNull())).willReturn(detail(id, List.of()));
    String body =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,"
                + "\"targetRestSeconds\":0,\"targetSets\":0}]}")
            .formatted(id, UuidV7.generate(), UuidV7.generate());

    // When
    mockMvc
        .perform(post(ROUTINES).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isCreated());

    // Then
    ArgumentCaptor<com.reprise.routine.dto.request.CreateRoutineRequest> captured =
        ArgumentCaptor.forClass(com.reprise.routine.dto.request.CreateRoutineRequest.class);
    verify(routineService).create(eq(USER), captured.capture(), isNull());
    assertThat(captured.getValue().exercises())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.targetRestSeconds()).isEqualTo((short) 0);
              assertThat(entry.targetSets()).isEqualTo((short) 0);
            });
  }

  @Test
  void should_replaceAndKeepTheZero_when_targetRestSecondsIsZeroOrAbsent() throws Exception {
    // Given
    given(routineService.replace(eq(USER), eq(ROUTINE), eq(0), any(), isNull()))
        .willReturn(detail(ROUTINE, List.of()));
    String body =
        ("{\"name\":\"Push Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,"
                + "\"targetRestSeconds\":0},"
                + "{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":1}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), UuidV7.generate(), UuidV7.generate());

    // When
    mockMvc
        .perform(
            put(ONE_ROUTINE, ROUTINE)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk());

    // Then
    ArgumentCaptor<com.reprise.routine.dto.request.ReplaceRoutineRequest> captured =
        ArgumentCaptor.forClass(com.reprise.routine.dto.request.ReplaceRoutineRequest.class);
    verify(routineService).replace(eq(USER), eq(ROUTINE), eq(0), captured.capture(), isNull());
    assertThat(captured.getValue().exercises().get(0).targetRestSeconds()).isEqualTo((short) 0);
    assertThat(captured.getValue().exercises().get(1).targetRestSeconds()).isNull();
  }
}
