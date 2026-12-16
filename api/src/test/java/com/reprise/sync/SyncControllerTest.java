package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.security.CurrentUser;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.ConflictResponse;
import com.reprise.sync.dto.response.PullResponse;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.sync.dto.response.SyncStatusResponse;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * A web slice does not load {@code SecurityConfig}, so without {@code addFilters = false} these
 * requests would meet Boot's default chain and answer 401 before the controller ran — the identical
 * reason {@code WorkoutSessionControllerTest} gives for the same annotation. The principal goes
 * into the holder directly, as that class does.
 *
 * <p>Both collaborators are {@code @MockitoBean}, so nothing here proves a protocol rule — {@code
 * SyncServiceTest} and {@code PullAssemblerTest} own those. This class stays to transport concerns:
 * routing, the batch bound rendered as Problem Details rather than a 500, that a malformed cursor
 * is a 400 and not a 500, that {@code full} and the page size reach the assembler, and that a
 * refusal of one mutation is reported inside a 200 rather than as an HTTP error.
 */
@WebMvcTest(controllers = SyncController.class)
@AutoConfigureMockMvc(addFilters = false)
class SyncControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ENTITY = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

  private static final String PUSH = "/api/v1/sync/push";
  private static final String PULL = "/api/v1/sync/pull";

  /** What an absent `types` parameter resolves to before the assembler is called. */
  private static final Set<SyncEntityType> ALL_TYPES = EnumSet.allOf(SyncEntityType.class);

  private static final String STATUS = "/api/v1/sync/status";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @MockitoBean private SyncService syncService;
  @MockitoBean private PullAssembler pullAssembler;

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

  @Test
  void should_return200WithBothLists_when_pushing() throws Exception {
    // given
    given(syncService.push(eq(USER), any()))
        .willReturn(new PushResponse(List.of(ENTITY), List.of(), NOW));

    // when / then
    mockMvc
        .perform(
            post(PUSH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(batchOf(1, SyncEntityType.WORKOUT_SESSION))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isArray())
        .andExpect(jsonPath("$.conflicts").isArray())
        .andExpect(jsonPath("$.serverTime").exists());
  }

  @Test
  void should_return400_when_theBatchExceeds500() throws Exception {
    // given: BR-09, declared once on PushRequest and never restated in the controller
    String oversize = body(batchOf(PushRequest.MAX_MUTATIONS + 1, SyncEntityType.ROUTINE));

    // when / then: a Problem Details body, not a 500
    mockMvc
        .perform(post(PUSH).contentType(MediaType.APPLICATION_JSON).content(oversize))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").exists())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("mutations"));
  }

  @Test
  void should_reportOneRefusedMutationInsideA200_when_theBatchNamesAnUnpushableType()
      throws Exception {
    // given: EXERCISE flows down only, and SyncService expresses that as a FORBIDDEN conflict
    // entry rather than by throwing — the pushable rule has one implementation, in the enum.
    given(syncService.push(eq(USER), any()))
        .willReturn(
            new PushResponse(
                List.of(),
                List.of(
                    new ConflictResponse(
                        SyncEntityType.EXERCISE,
                        ENTITY,
                        ConflictReason.FORBIDDEN,
                        null,
                        null,
                        null,
                        null)),
                NOW));

    // when / then: the transport must not turn a per-mutation refusal into an HTTP error — a
    // batch of 500 in which one names a catalogue row still has 499 to apply.
    mockMvc
        .perform(
            post(PUSH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(batchOf(1, SyncEntityType.EXERCISE))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("FORBIDDEN"));
  }

  @Test
  void should_return400_when_theCursorIsMalformed() throws Exception {
    // given: a payload that is not a version-3 cursor at all. The decode lives in PullAssembler,
    // which is mocked here, so the stub raises whatever CursorCodec itself raises for that input
    // rather than a hand-made stand-in — the assertion below then covers both halves of the
    // claim: that decodeInstant refuses with InvalidRequestException, and that the advice renders
    // it as 400 Problem Details rather than letting it 500.
    String malformed = "bm90LWEtY3Vyc29y";
    given(pullAssembler.pull(eq(USER), eq(malformed), anyInt(), anyBoolean(), anySet()))
        .willAnswer(invocation -> CursorCodec.decodeInstant(malformed));

    // when / then
    mockMvc
        .perform(get(PULL).param("cursor", malformed))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").exists())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }

  @Test
  void should_passTheCursorAndLimitThrough_when_pulling() throws Exception {
    // given
    String cursor = CursorCodec.encode(new InstantPosition(NOW.minusSeconds(3600), ENTITY));
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), cursor, false, NOW, List.of()));

    // when
    mockMvc
        .perform(get(PULL).param("cursor", cursor).param("limit", "10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.nextCursor").value(cursor))
        .andExpect(jsonPath("$.hasMore").value(false));

    // then: the controller relays, it does not interpret — full defaults to an incremental pull
    verify(pullAssembler).pull(USER, cursor, 10, false, ALL_TYPES);
  }

  @Test
  void should_leaveThePageSizeToCursorRequest_when_noLimitIsGiven() throws Exception {
    // given
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), null, false, NOW, List.of()));

    // when
    mockMvc.perform(get(PULL)).andExpect(status().isOk());

    // then: 0 means "unspecified" to CursorRequest, which owns the default and the maximum. The
    // controller does not get a second opinion about how big a page may be.
    ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
    verify(pullAssembler).pull(eq(USER), eq(null), limit.capture(), eq(false), eq(ALL_TYPES));
    assertThat(new CursorRequest(null, limit.getValue()).limit())
        .isEqualTo(CursorRequest.DEFAULT_LIMIT);
  }

  @Test
  void should_requestAFullResync_when_fullIsTrue() throws Exception {
    // given
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), null, false, NOW, List.of()));

    // when: a client whose cursor predates the tombstone horizon has to reload wholesale
    mockMvc.perform(get(PULL).param("full", "true")).andExpect(status().isOk());

    // then
    verify(pullAssembler).pull(USER, null, 0, true, ALL_TYPES);
  }

  @Test
  void should_narrowTheFeedToWhatTheClientCanRead_when_typesIsGiven() throws Exception {
    // given: a client that names the types it understands. Without this the feed's single merged
    // cursor makes one unreadable type stall every type, because there is no per-type position to
    // leave behind.
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), null, false, NOW, List.of()));

    // when
    mockMvc.perform(get(PULL).param("types", "ROUTINE,PLACE")).andExpect(status().isOk());

    // then
    verify(pullAssembler)
        .pull(USER, null, 0, false, Set.of(SyncEntityType.ROUTINE, SyncEntityType.PLACE));
  }

  @Test
  void should_stillServeEveryType_when_typesIsAbsent() throws Exception {
    // given: every client built before this parameter existed. Absent has to keep meaning
    // "everything" or shipping the parameter empties their feed.
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), null, false, NOW, List.of()));

    // when
    mockMvc.perform(get(PULL)).andExpect(status().isOk());

    // then
    verify(pullAssembler).pull(USER, null, 0, false, ALL_TYPES);
  }

  @Test
  void should_return200_when_typesNamesSomethingThisServerDoesNotHave() throws Exception {
    // given: a client deployed ahead of the server. The whole point of the parameter is to let the
    // two ends differ, so an unknown name is ignored rather than rejected — a 400 here would break
    // sync for exactly the client the negotiation exists to serve.
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(new PullResponse(List.of(), List.of(), null, false, NOW, List.of()));

    // when / then
    mockMvc
        .perform(get(PULL).param("types", "ROUTINE,BODY_MEASUREMENT"))
        .andExpect(status().isOk());

    verify(pullAssembler).pull(USER, null, 0, false, Set.of(SyncEntityType.ROUTINE));
  }

  @Test
  void should_tellTheClientWhatItWithheld_when_theServerHasATypeTheClientDidNotAskFor()
      throws Exception {
    // given: the field that keeps filtering honest. Withholding silently would turn a loud stall
    // into a permanently empty table, which is the worse of the two failures.
    given(pullAssembler.pull(eq(USER), any(), anyInt(), anyBoolean(), anySet()))
        .willReturn(
            new PullResponse(
                List.of(), List.of(), null, false, NOW, List.of(SyncEntityType.PLACE)));

    // when / then
    mockMvc
        .perform(get(PULL).param("types", "ROUTINE"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.omittedTypes[0]").value("PLACE"));
  }

  @Test
  void should_reportTheTombstoneHorizon_when_askingForStatus() throws Exception {
    // given
    given(syncService.status(USER))
        .willReturn(new SyncStatusResponse(NOW, NOW.minusSeconds(60), NOW.minusSeconds(3600)));

    // when / then
    mockMvc
        .perform(get(STATUS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverTime").value("2026-08-21T12:00:00Z"))
        .andExpect(jsonPath("$.latestChangeAt").value("2026-08-21T11:59:00Z"))
        .andExpect(jsonPath("$.tombstoneHorizon").value("2026-08-21T11:00:00Z"));
  }

  @Test
  void should_omitTheNullableFields_when_theUserHasNoRowsAtAll() throws Exception {
    // given: a brand-new account — nothing changed, nothing deleted
    given(syncService.status(USER)).willReturn(new SyncStatusResponse(NOW, null, null));

    // when / then: both are nullable, and non_null inclusion means absent rather than "null".
    // serverTime still answers, because clock drift is a question this route can always answer.
    mockMvc
        .perform(get(STATUS))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverTime").exists())
        .andExpect(jsonPath("$.latestChangeAt").doesNotExist())
        .andExpect(jsonPath("$.tombstoneHorizon").doesNotExist());
  }

  @Test
  void should_return403AndDoNothing_when_theCallerIsAnotherPrincipalType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then: all three routes, since each takes the caller from the principal separately
    mockMvc
        .perform(
            post(PUSH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(batchOf(1, SyncEntityType.ROUTINE))))
        .andExpect(status().isForbidden());
    mockMvc.perform(get(PULL)).andExpect(status().isForbidden());
    mockMvc.perform(get(STATUS)).andExpect(status().isForbidden());
    verify(syncService, never()).push(any(), any());
    verify(pullAssembler, never()).pull(any(), any(), anyInt(), anyBoolean(), anySet());
    verify(syncService, never()).status(any());
  }

  private String body(PushRequest request) throws Exception {
    return objectMapper.writeValueAsString(request);
  }

  private static PushRequest batchOf(int size, SyncEntityType type) {
    List<MutationRequest> mutations =
        IntStream.range(0, size)
            .mapToObj(
                i ->
                    new MutationRequest(
                        type, SyncOperation.UPSERT, UuidV7.generate(), 1, NOW, null, null))
            .toList();
    return new PushRequest(UuidV7.generate(), mutations);
  }
}
