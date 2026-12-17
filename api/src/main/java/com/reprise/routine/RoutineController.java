package com.reprise.routine;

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
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.PatchRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * The eight routine routes: two reads, create, full replace, partial update, soft delete, duplicate
 * and drafting a routine from a session. Every one of them takes the caller from the authenticated
 * principal through {@link CurrentUser#require}, exactly as {@code ExerciseController} does — the
 * argument resolver answers null for a principal of another type rather than failing, so an
 * unguarded dereference is a 500 for a caller the chain admitted.
 *
 * <p>This is also the class that makes {@code @Valid} on {@code CreateRoutineRequest}, {@code
 * ReplaceRoutineRequest} and {@code PatchRoutineRequest} live: nothing bound those bodies with it
 * before this controller existed, so their declared bounds — including {@code @Valid} cascading
 * into {@code RoutineExerciseFields} — were inert.
 */
@RestController
@RequestMapping("/api/v1/routines")
@RequiredArgsConstructor
class RoutineController {

  private final RoutineService routineService;

  /**
   * Binds from the raw parameter map rather than with {@code @RequestParam}, exactly as {@code
   * ExerciseController.search} does: Spring drops an unknown parameter silently, and a client that
   * misspelt {@code includeArchived} would otherwise be shown the unfiltered list as though it had
   * been filtered.
   */
  @GetMapping
  @Parameter(
      name = "includeArchived",
      in = ParameterIn.QUERY,
      description = RoutineSearchCriteria.INCLUDE_ARCHIVED_DESCRIPTION,
      schema = @Schema(type = "boolean", defaultValue = "false"))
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
  CursorPage<RoutineSummaryResponse> list(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    return routineService.list(
        CurrentUser.require(currentUser).userId(),
        RoutineSearchCriteria.from(request.getParameterMap()));
  }

  /**
   * A routine that is absent, tombstoned or another user's is one answer: 404 for all three, so a
   * stranger's routine cannot be told apart from one that never existed.
   */
  @GetMapping("/{id}")
  RoutineDetailResponse get(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    return routineService.get(CurrentUser.require(currentUser).userId(), id);
  }

  @PostMapping
  ResponseEntity<RoutineDetailResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateRoutineRequest request) {
    RoutineDetailResponse created =
        routineService.create(CurrentUser.require(currentUser).userId(), request, null);
    return ResponseEntity.created(URI.create("/api/v1/routines/" + created.id())).body(created);
  }

  @PutMapping("/{id}")
  RoutineDetailResponse replace(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody ReplaceRoutineRequest request) {
    return routineService.replace(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request, null);
  }

  @PatchMapping("/{id}")
  RoutineDetailResponse patch(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody PatchRoutineRequest request) {
    return routineService.patch(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch) {
    routineService.delete(CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }

  /**
   * No {@code If-Match}: this creates a new routine rather than modifying the source, so there is
   * no version of the copy for the client to have held yet. The response's own {@code id} is the
   * copy's, which is why the {@code Location} is built from it rather than from the path variable.
   */
  @PostMapping("/{id}/duplicate")
  ResponseEntity<RoutineDetailResponse> duplicate(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    RoutineDetailResponse copy =
        routineService.duplicate(CurrentUser.require(currentUser).userId(), id);
    return ResponseEntity.created(URI.create("/api/v1/routines/" + copy.id())).body(copy);
  }

  /**
   * No {@code If-Match}: this creates a routine rather than modifying the session. The source
   * session's version does not move. {@code 409 DUPLICATE_RESOURCE} when the body's {@code id}
   * already names a routine.
   *
   * <p>{@code dryRun} is parsed as the literal {@code true} or {@code false} and nothing else:
   * {@code Boolean.parseBoolean} answers false to everything that is not {@code "true"}, so {@code
   * dryRun=yes} would silently write the row the caller was asking to preview. Of this parameter's
   * two failure directions, that is the irreversible one. A preview answers {@code 200} with no
   * {@code Location} and writes nothing.
   *
   * <p>Bound from the raw parameter map rather than with {@code @RequestParam}: Spring drops an
   * unknown parameter silently, so {@code ?dryrun=true} would write the row. {@link
   * DryRunCriteria#from} closes that at the name level, as it does on the session aggregate's
   * {@code from-routine} route.
   */
  @PostMapping("/from-session/{sessionId}")
  @Parameter(
      name = "dryRun",
      in = ParameterIn.QUERY,
      description = DryRunCriteria.OPENAPI_DESCRIPTION,
      schema = @Schema(type = "boolean", defaultValue = "false"))
  ResponseEntity<RoutineDetailResponse> draftFromSession(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID sessionId,
      HttpServletRequest httpRequest,
      @Valid @RequestBody(required = false) DraftRoutineRequest request) {
    boolean preview = DryRunCriteria.from(httpRequest.getParameterMap()).preview();
    RoutineDetailResponse routine =
        routineService.draftFromSession(
            CurrentUser.require(currentUser).userId(), sessionId, request, preview);
    return preview
        ? ResponseEntity.ok(routine)
        : ResponseEntity.created(URI.create("/api/v1/routines/" + routine.id())).body(routine);
  }
}
