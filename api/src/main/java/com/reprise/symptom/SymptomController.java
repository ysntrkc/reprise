package com.reprise.symptom;

import static com.reprise.common.web.ConditionalRequests.requireIfMatch;

import java.net.URI;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
import com.reprise.common.web.DateRangePageCriteria;
import com.reprise.common.web.QueryParameterValidation;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * The symptom diary over REST, for personal API tokens (spec 2026-10-04 §5). Every handler forbids
 * storage first, before anything can fail, so an error answer is never cacheable either; a request
 * refused before the handler runs carries Spring Security's default {@code no-store}.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class SymptomController {

  private static final Set<String> PAGE_PARAMETERS = Set.of("cursor", "limit");

  private final SymptomService service;
  private final SymptomRestWriter writer;

  @GetMapping("/symptoms")
  @Parameter(
      name = "from",
      in = ParameterIn.QUERY,
      description = DateRangePageCriteria.FROM_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
  @Parameter(
      name = "to",
      in = ParameterIn.QUERY,
      description = DateRangePageCriteria.TO_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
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
  @Parameter(
      name = "bodyRegion",
      in = ParameterIn.QUERY,
      description = SymptomListCriteria.BODY_REGION_DESCRIPTION,
      schema = @Schema(implementation = BodyRegion.class))
  @Parameter(
      name = "minSeverity",
      in = ParameterIn.QUERY,
      description = SymptomListCriteria.MIN_SEVERITY_DESCRIPTION,
      schema = @Schema(type = "integer", format = "int32", minimum = "0", maximum = "10"))
  CursorPage<SymptomEntryResponse> list(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    SymptomListCriteria criteria = SymptomListCriteria.from(request.getParameterMap());
    return service.listEntries(
        CurrentUser.require(currentUser).userId(),
        criteria.range().from(),
        criteria.range().to(),
        criteria.bodyRegion(),
        criteria.minSeverity(),
        criteria.range().cursor(),
        criteria.range().limit());
  }

  @GetMapping("/symptoms/{id}")
  @Operation(operationId = "get_4") // Preserve the published id when writes move this path earlier.
  SymptomEntryResponse get(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    return service.getEntry(CurrentUser.require(currentUser).userId(), id);
  }

  @GetMapping("/symptom-issues")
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
  CursorPage<SymptomIssueResponse> issues(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    QueryParameterValidation.requireKnown(request.getParameterMap(), PAGE_PARAMETERS);
    DateRangePageCriteria criteria = DateRangePageCriteria.from(request.getParameterMap());
    return service.listIssues(
        CurrentUser.require(currentUser).userId(), criteria.cursor(), criteria.limit());
  }

  @PostMapping("/symptoms")
  // @ResponseStatus is for the published contract; springdoc documents 201 only with the
  // annotation.
  @ResponseStatus(HttpStatus.CREATED)
  ResponseEntity<SymptomEntryResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateSymptomEntryRequest body,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    SymptomEntryResponse created = writer.create(CurrentUser.require(currentUser).userId(), body);
    return ResponseEntity.created(URI.create("/api/v1/symptoms/" + created.id())).body(created);
  }

  @PatchMapping("/symptoms/{id}")
  SymptomEntryResponse patchSymptomEntry(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @Parameter(required = true) @RequestHeader(value = HttpHeaders.IF_MATCH, required = false)
          Integer ifMatch,
      @Valid @RequestBody PatchSymptomEntryRequest body,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    return writer.patch(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), body);
  }

  @DeleteMapping("/symptoms/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void deleteSymptomEntry(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @Parameter(required = true) @RequestHeader(value = HttpHeaders.IF_MATCH, required = false)
          Integer ifMatch,
      HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    writer.delete(CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }
}
