package com.reprise.analytics;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.analytics.dto.response.PersonalRecordsResponse;
import com.reprise.analytics.dto.response.ProgressionResponse;
import com.reprise.analytics.dto.response.TrainingSummaryResponse;
import com.reprise.common.web.DateRangePageCriteria;
import com.reprise.common.web.QueryParameterValidation;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * Caller-scoped analytics. Query parameters bind from the raw parameter map rather than with
 * {@code @RequestParam}, as {@code RoutineController.list} and {@code SessionController.lastValues}
 * do: Spring drops an unrecognised {@code @RequestParam} silently, so a misspelt filter would
 * otherwise return unfiltered data as though it had been filtered.
 */
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
class AnalyticsController {

  private static final Set<String> PERSONAL_RECORDS_KNOWN_PARAMETERS = Set.of("exerciseId");

  private final ProgressionService progressionService;
  private final PersonalRecordService personalRecordService;
  private final TrainingSummaryService trainingSummaryService;

  @Operation(
      summary = "Summarise training over an inclusive date range",
      description =
          "Requires from and to ISO dates covering 1–366 days and analytics:read for tokens.",
      responses = {
        @ApiResponse(responseCode = "200", description = "Training summary"),
        @ApiResponse(
            responseCode = "400",
            description =
                "Missing, invalid, repeated or unknown parameters, reversed dates or more than 366 days",
            content = @Content),
        @ApiResponse(responseCode = "401", description = "Unauthenticated", content = @Content),
        @ApiResponse(
            responseCode = "403",
            description = "Token lacks analytics:read",
            content = @Content)
      })
  @GetMapping("/summary")
  @Parameter(
      name = "from",
      in = ParameterIn.QUERY,
      required = true,
      description = SummaryCriteria.FROM_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
  @Parameter(
      name = "to",
      in = ParameterIn.QUERY,
      required = true,
      description = SummaryCriteria.TO_DESCRIPTION,
      schema = @Schema(type = "string", format = "date"))
  TrainingSummaryResponse summary(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    SummaryCriteria criteria = SummaryCriteria.from(request.getParameterMap());
    return trainingSummaryService.summary(
        CurrentUser.require(currentUser).userId(), criteria.from(), criteria.to());
  }

  @GetMapping("/progression")
  @Parameter(
      name = "exerciseId",
      in = ParameterIn.QUERY,
      required = true,
      description = ProgressionCriteria.EXERCISE_ID_DESCRIPTION,
      schema = @Schema(type = "string", format = "uuid"))
  @Parameter(
      name = "metric",
      in = ParameterIn.QUERY,
      required = true,
      description = ProgressionCriteria.METRIC_DESCRIPTION,
      schema = @Schema(implementation = MetricType.class))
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
  ProgressionResponse progression(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    ProgressionCriteria criteria = ProgressionCriteria.from(request.getParameterMap());
    return progressionService.progression(
        CurrentUser.require(currentUser).userId(),
        criteria.exerciseId(),
        criteria.metric(),
        criteria.from(),
        criteria.to());
  }

  /**
   * {@code exerciseId} is the only parameter this route knows, and it is optional: absent, it
   * narrows to nothing and {@link PersonalRecordService#records} answers with every exercise the
   * caller has history for.
   */
  @GetMapping("/personal-records")
  @Parameter(
      name = "exerciseId",
      in = ParameterIn.QUERY,
      description =
          "Only this exercise's records; absent answers for every exercise with history. A malformed"
              + " id is refused with 400.",
      schema = @Schema(type = "string", format = "uuid"))
  PersonalRecordsResponse personalRecords(
      @AuthenticationPrincipal CurrentUser currentUser, HttpServletRequest request) {
    return personalRecordService.records(
        CurrentUser.require(currentUser).userId(), exerciseId(request.getParameterMap()));
  }

  private static UUID exerciseId(Map<String, String[]> parameterMap) {
    QueryParameterValidation.requireKnown(parameterMap, PERSONAL_RECORDS_KNOWN_PARAMETERS);
    return QueryParameterValidation.uuid(
        "exerciseId", QueryParameterValidation.single(parameterMap, "exerciseId"));
  }
}
