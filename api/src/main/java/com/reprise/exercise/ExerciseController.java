package com.reprise.exercise;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.exercise.dto.request.CreateExerciseRequest;
import com.reprise.exercise.dto.request.UpdateExerciseRequest;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.exercise.dto.response.ExerciseFiltersResponse;
import com.reprise.exercise.dto.response.ExerciseResponse;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * The catalogue's three read routes and the three writes an owner may make to their own exercises.
 * Every one of them takes the caller from the authenticated principal through {@link
 * CurrentUser#require}: the argument resolver answers null for a principal of another type rather
 * than failing, so an unguarded dereference is a 500 for a caller the chain admitted.
 */
@RestController
@RequestMapping("/api/v1/exercises")
@RequiredArgsConstructor
class ExerciseController {

  private final ExerciseCatalogService exerciseCatalogService;
  private final ExerciseFilterService exerciseFilterService;

  /**
   * Binds from the raw parameter map rather than with {@code @RequestParam} so that a parameter
   * this endpoint does not understand can be refused. Spring drops an unknown one silently, and
   * specification §4.4 requires a 400 — a client that misspelt a filter would otherwise be shown
   * the unfiltered catalogue as though it had been filtered.
   */
  @GetMapping
  @Parameter(
      name = "q",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.Q_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "equipment",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.EQUIPMENT_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "muscle",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.MUSCLE_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "category",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.CATEGORY_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "level",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.LEVEL_DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "ownedOnly",
      in = ParameterIn.QUERY,
      description = ExerciseSearchCriteria.OWNED_ONLY_DESCRIPTION,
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
  CursorPage<ExerciseResponse> search(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    return exerciseCatalogService.search(
        CurrentUser.require(currentUser).userId(),
        ExerciseSearchCriteria.from(request.getParameterMap()));
  }

  /**
   * The values the catalogue can be filtered by. Declared above {@code /{id}} because that is the
   * route it would otherwise be read as — Spring prefers the literal segment over the variable one,
   * so the order is for the reader rather than for the resolver, and {@code ExerciseFiltersIT} is
   * what says so: before this mapping existed, the same request answered 400 on a UUID it could not
   * parse.
   *
   * <p>The answer carries nothing of the caller's, which is what makes one cached copy safe to
   * serve to all of them. The principal is still required — an authenticated caller holding another
   * kind of credential has no answer here rather than a 500 from an unguarded dereference.
   */
  @GetMapping("/filters")
  ExerciseFiltersResponse filters(@AuthenticationPrincipal CurrentUser currentUser) {
    CurrentUser.require(currentUser);
    return exerciseFilterService.filters();
  }

  /**
   * A row that is absent, tombstoned or another user's is one answer, and the service makes it: 404
   * for all three, so a stranger's exercise cannot be told apart from one that never existed.
   */
  @GetMapping("/{id}")
  ExerciseDetailResponse get(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    return exerciseCatalogService.get(CurrentUser.require(currentUser).userId(), id);
  }

  @PostMapping
  ResponseEntity<ExerciseDetailResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateExerciseRequest request) {
    ExerciseDetailResponse created =
        exerciseCatalogService.create(CurrentUser.require(currentUser).userId(), request);
    return ResponseEntity.created(URI.create("/api/v1/exercises/" + created.id())).body(created);
  }

  @PatchMapping("/{id}")
  ExerciseDetailResponse update(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody UpdateExerciseRequest request) {
    return exerciseCatalogService.update(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch) {
    exerciseCatalogService.delete(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }
}
