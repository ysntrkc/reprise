package com.reprise.measurement;

import static com.reprise.common.web.ConditionalRequests.requireIfMatch;

import java.net.URI;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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
import com.reprise.common.web.DateRangePageCriteria;
import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;
import com.reprise.measurement.dto.response.MeasurementSeriesResponse;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/body-measurements")
@RequiredArgsConstructor
class BodyMeasurementController {

  private final BodyMeasurementService service;

  @GetMapping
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
  CursorPage<BodyMeasurementResponse> list(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    DateRangePageCriteria criteria = DateRangePageCriteria.from(request.getParameterMap());
    return service.list(
        CurrentUser.require(currentUser).userId(),
        criteria.from(),
        criteria.to(),
        criteria.cursor(),
        criteria.limit());
  }

  @GetMapping("/series")
  @Parameter(
      name = "field",
      in = ParameterIn.QUERY,
      required = true,
      description = MeasurementSeriesCriteria.FIELD_DESCRIPTION,
      schema =
          @Schema(
              type = "string",
              allowableValues = {
                "weightKg",
                "bodyFatPercent",
                "waistCm",
                "chestCm",
                "hipCm",
                "armCm",
                "thighCm",
                "neckCm"
              }))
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
  MeasurementSeriesResponse series(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    MeasurementSeriesCriteria criteria = MeasurementSeriesCriteria.from(request.getParameterMap());
    return service.series(
        CurrentUser.require(currentUser).userId(),
        criteria.field(),
        criteria.from(),
        criteria.to());
  }

  @GetMapping("/{id}")
  BodyMeasurementResponse get(
      @AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    return service.get(CurrentUser.require(currentUser).userId(), id);
  }

  @PostMapping
  ResponseEntity<BodyMeasurementResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Validated(SaveBodyMeasurementRequest.Create.class) @RequestBody
          SaveBodyMeasurementRequest request) {
    BodyMeasurementResponse created =
        service.create(CurrentUser.require(currentUser).userId(), request);
    return ResponseEntity.created(URI.create("/api/v1/body-measurements/" + created.id()))
        .body(created);
  }

  @PutMapping("/{id}")
  BodyMeasurementResponse update(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch,
      @Valid @RequestBody SaveBodyMeasurementRequest request) {
    return service.update(
        CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch), request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) Integer ifMatch) {
    service.delete(CurrentUser.require(currentUser).userId(), id, requireIfMatch(ifMatch));
  }
}
