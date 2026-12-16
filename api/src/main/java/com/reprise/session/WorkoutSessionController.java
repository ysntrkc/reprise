package com.reprise.session;

import static com.reprise.common.web.ConditionalRequests.requireIfMatch;

import java.net.URI;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.web.DryRunCriteria;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.LastValuesResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.session.dto.response.WorkoutSessionSummary;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * The ten session routes: history, last values, one read, create, full replace, partial update,
 * soft delete, the two state-machine transitions and drafting from a routine — the direct analogue
 * of {@code RoutineController}, one level deeper: a session's children (exercises) carry children
 * of their own (sets), which is what makes {@code @Valid} cascade two levels here rather than one.
 * Every route takes the caller from the authenticated principal through {@link
 * CurrentUser#require}, exactly as {@code RoutineController} does — the argument resolver answers
 * null for a principal of another type rather than failing, so an unguarded dereference is a 500
 * for a caller the chain admitted.
 *
 * <p>Package-private, in {@code com.reprise.session} rather than a sub-package: {@link
 * WorkoutSessionService} is itself package-private, and widening it to reach a sub-package
 * controller is not in this task's scope.
 *
 * <p>This is also the class that makes {@code @Valid} on {@code CreateSessionRequest}, {@code
 * ReplaceSessionRequest}, {@code PatchSessionRequest} and {@code CompleteSessionRequest} live:
 * nothing bound those bodies with it before this controller existed, so their declared bounds —
 * including {@code @Valid} cascading from {@code CreateSessionRequest.exercises} and {@code
 * ReplaceSessionRequest.exercises} into {@code SessionExerciseFields.sets}, and from there into
 * {@code ExerciseSetFields} — were inert.
 */
@RestController
@RequestMapping("/api/v1/workout-sessions")
@RequiredArgsConstructor
class WorkoutSessionController {

  private final WorkoutSessionService workoutSessionService;

  /**
   * Binds from the raw parameter map rather than with {@code @RequestParam}, exactly as {@code
   * RoutineController.list} does: Spring drops an unknown parameter silently, and a client that
   * misspelt a filter would otherwise be shown the unfiltered history as though it had been
   * filtered.
   */
  @GetMapping
  @Parameter(
      name = "from",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.FROM_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
  @Parameter(
      name = "to",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.TO_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
  @Parameter(
      name = "placeId",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.PLACE_ID_DESCRIPTION,
      schema = @Schema(type = "string", format = "uuid"))
  @Parameter(
      name = "routineId",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.ROUTINE_ID_DESCRIPTION,
      schema = @Schema(type = "string", format = "uuid"))
  @Parameter(
      name = "exerciseId",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.EXERCISE_ID_DESCRIPTION,
      schema = @Schema(type = "string", format = "uuid"))
  @Parameter(
      name = "status",
      in = ParameterIn.QUERY,
      description = SessionSearchCriteria.STATUS_DESCRIPTION,
      schema = @Schema(implementation = SessionStatus.class))
  @Parameter(
      name = "cursor",
      in = ParameterIn.QUERY,
      description = CursorRequest.CURSOR_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "limit",
      in = ParameterIn.QUERY,
      description = CursorRequest.LIMIT_DESCRIPTION,
      schema =
          @Schema(
              type = "integer",
              format = "int32",
              minimum = "0",
              maximum = CursorRequest.MAX_LIMIT_TEXT,
              defaultValue = CursorRequest.DEFAULT_LIMIT_TEXT))
  CursorPage<WorkoutSessionSummary> list(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    return workoutSessionService.list(
        CurrentUser.require(currentUser).userId(),
        SessionSearchCriteria.from(request.getParameterMap()));
  }

  /**
   * Declared before {@code @GetMapping("/{id}")} for readability only — Spring's {@code
   * PathPattern} matching prefers a literal segment over a template regardless of declaration
   * order, so {@code /last-values} reaches this method rather than being parsed as a session id and
   * refused as a malformed UUID. {@code
   * WorkoutSessionControllerTest#should_answerTheLastValuesRoute_when_thePathIsLastValuesRatherThanAnId}
   * is what keeps that true if either mapping changes.
   *
   * <p>Binds from the raw parameter map rather than with {@code @RequestParam}, exactly as {@link
   * #list} does: Spring drops an unknown parameter silently.
   */
  @GetMapping("/last-values")
  @Parameter(
      name = "exerciseIds",
      in = ParameterIn.QUERY,
      required = true,
      description = LastValuesCriteria.EXERCISE_IDS_DESCRIPTION,
      schema = @Schema(type = "string"))
  LastValuesResponse lastValues(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    return workoutSessionService.lastValues(
        CurrentUser.require(currentUser).userId(),
        LastValuesCriteria.from(request.getParameterMap()));
  }

  /**
   * A session that is absent, tombstoned or another user's is one answer: 404 for all three, so a
   * stranger's session cannot be told apart from one that never existed.
   */
  @GetMapping("/{id}")
  WorkoutSessionResponse get(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    return workoutSessionService.get(CurrentUser.require(currentUser).userId(), id);
  }

  @PostMapping
  ResponseEntity<WorkoutSessionResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateSessionRequest request) {
    WorkoutSessionResponse created =
        workoutSessionService.create(CurrentUser.require(currentUser).userId(), request, null);
    return ResponseEntity.created(URI.create("/api/v1/workout-sessions/" + created.id()))
        .body(created);
  }

  @PutMapping("/{id}")
  WorkoutSessionResponse replace(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody ReplaceSessionRequest request) {
    return workoutSessionService.replace(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request, null);
  }

  @PatchMapping("/{id}")
  WorkoutSessionResponse patch(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody PatchSessionRequest request) {
    return workoutSessionService.patch(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch) {
    workoutSessionService.delete(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }

  /** {@code DRAFT → COMPLETED}. Rules and their reasons: {@link SessionStateMachine#complete}. */
  @PostMapping("/{id}/complete")
  WorkoutSessionResponse complete(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody CompleteSessionRequest request) {
    return workoutSessionService.complete(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request);
  }

  /**
   * {@code COMPLETED → DRAFT}, within BR-03's window. Rules and their reasons: {@link
   * SessionStateMachine#reopen}. No request body: the transition carries no client-suppliable field
   * of its own, unlike {@link #complete}.
   */
  @PostMapping("/{id}/reopen")
  WorkoutSessionResponse reopen(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch) {
    return workoutSessionService.reopen(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }

  /**
   * No {@code If-Match}: this creates a session rather than modifying the routine, so there is no
   * version of the draft the caller could already hold — the same reasoning {@code
   * RoutineController.duplicate} carries. The source routine's own version does not move.
   *
   * <p>{@code dryRun} is parsed as the literal {@code true} or {@code false} and nothing else,
   * exactly as {@code includeArchived} is on {@code GET /routines}: {@code Boolean.parseBoolean}
   * answers false to everything that is not {@code "true"}, so {@code dryRun=yes} would silently
   * write the row the caller was asking to preview. Of this parameter's two failure directions,
   * that is the irreversible one.
   *
   * <p>Bound from the raw parameter map, exactly as {@link #list} and {@link #lastValues} are,
   * rather than with {@code @RequestParam(required = false) String dryRun}: Spring drops an unknown
   * parameter silently, so {@code @RequestParam} would answer {@code dryRun=null} — write the row —
   * to a request naming this parameter with any other case, such as the realistic {@code
   * ?dryrun=true}. That is the same irreversible failure direction the value-level parsing above
   * already closes, left open at the name level; {@link DryRunCriteria#from} closes it the way
   * {@code SessionSearchCriteria.from} and {@code LastValuesCriteria.from} close it for their own
   * routes on this aggregate.
   */
  @PostMapping("/from-routine/{routineId}")
  @Parameter(
      name = "dryRun",
      in = ParameterIn.QUERY,
      description = DryRunCriteria.OPENAPI_DESCRIPTION,
      schema = @Schema(type = "boolean", defaultValue = "false"))
  ResponseEntity<WorkoutSessionResponse> draftFromRoutine(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID routineId,
      HttpServletRequest httpRequest,
      @Valid @RequestBody(required = false) DraftSessionRequest request) {
    boolean preview = DryRunCriteria.from(httpRequest.getParameterMap()).preview();
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(
            CurrentUser.require(currentUser).userId(), routineId, request, preview);
    return preview
        ? ResponseEntity.ok(drafted)
        : ResponseEntity.created(URI.create("/api/v1/workout-sessions/" + drafted.id()))
            .body(drafted);
  }
}
