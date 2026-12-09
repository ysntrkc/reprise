package com.reprise.routine;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.routine.dto.request.CreateRoutineShareRequest;
import com.reprise.routine.dto.response.AcceptedShareResponse;
import com.reprise.routine.dto.response.IncomingShareResponse;
import com.reprise.routine.dto.response.OutgoingShareResponse;
import com.reprise.routine.dto.response.RoutineShareLinkResponse;
import com.reprise.routine.dto.response.SharedRoutinePayload;
import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class RoutineShareController {
  private final RoutineShareService shareService;
  private final RoutineShareAcceptor acceptor;
  private final SharedRoutineReader reader;
  private final AuthRateLimiter rateLimiter;

  @PostMapping("/routines/{id}/shares")
  @ApiResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = RoutineShareLinkResponse.class)))
  @ApiResponse(responseCode = "202", description = "Email share accepted for delivery; body {}")
  ResponseEntity<Object> share(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @Valid @RequestBody CreateRoutineShareRequest request) {
    return shareService
        .share(CurrentUser.require(currentUser).userId(), id, request)
        .<ResponseEntity<Object>>map(link -> ResponseEntity.status(HttpStatus.CREATED).body(link))
        .orElseGet(() -> ResponseEntity.accepted().body(Map.of()));
  }

  @GetMapping("/routine-shares/incoming")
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
  CursorPage<IncomingShareResponse> incoming(
      @AuthenticationPrincipal CurrentUser currentUser,
      @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "0") int limit) {
    return shareService.incoming(CurrentUser.require(currentUser).userId(), cursor, limit);
  }

  @GetMapping("/routine-shares/outgoing")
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
  CursorPage<OutgoingShareResponse> outgoing(
      @AuthenticationPrincipal CurrentUser currentUser,
      @RequestParam(required = false) UUID routineId,
      @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "0") int limit) {
    return shareService.outgoing(
        CurrentUser.require(currentUser).userId(), routineId, cursor, limit);
  }

  @GetMapping("/routine-shares/{id}")
  SharedRoutinePayload preview(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    return reader.previewById(CurrentUser.require(currentUser).userId(), id);
  }

  @PostMapping("/routine-shares/{id}/accept")
  @ApiResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = AcceptedShareResponse.class)))
  ResponseEntity<AcceptedShareResponse> accept(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    AcceptedShareResponse accepted =
        acceptor.acceptById(CurrentUser.require(currentUser).userId(), id);
    return ResponseEntity.created(URI.create("/api/v1/routines/" + accepted.routineId()))
        .body(accepted);
  }

  @PostMapping("/routine-shares/{id}/decline")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void decline(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    shareService.decline(CurrentUser.require(currentUser).userId(), id);
  }

  @DeleteMapping("/routine-shares/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    shareService.revoke(CurrentUser.require(currentUser).userId(), id);
  }

  @GetMapping("/routine-shares/token/{token}")
  ResponseEntity<SharedRoutinePayload> previewByToken(
      @PathVariable String token, HttpServletRequest http, HttpServletResponse response) {
    response.setHeader("Referrer-Policy", "no-referrer");
    response.setHeader("Cache-Control", "no-store");
    rateLimiter.checkShareToken(http.getRemoteAddr());
    return ResponseEntity.ok().body(reader.previewByToken(token));
  }

  @PostMapping("/routine-shares/token/{token}/accept")
  @ApiResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = AcceptedShareResponse.class)))
  ResponseEntity<AcceptedShareResponse> acceptByToken(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable String token,
      HttpServletRequest http,
      HttpServletResponse response) {
    response.setHeader("Referrer-Policy", "no-referrer");
    response.setHeader("Cache-Control", "no-store");
    rateLimiter.checkShareToken(http.getRemoteAddr());
    AcceptedShareResponse accepted =
        acceptor.acceptByToken(CurrentUser.require(currentUser).userId(), token);
    return ResponseEntity.created(URI.create("/api/v1/routines/" + accepted.routineId()))
        .body(accepted);
  }
}
