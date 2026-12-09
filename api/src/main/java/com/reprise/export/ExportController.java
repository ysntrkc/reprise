package com.reprise.export;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.web.DateRangePageCriteria;
import com.reprise.exception.InvalidRequestException;
import com.reprise.export.report.SymptomReportGenerator;
import com.reprise.security.CurrentUser;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * Streams a session export without creating a stored file. The servlet owns the output stream.
 *
 * <p>The endpoint table's {@code sessions:read} scope belongs to F-19 (v4); scope enforcement is
 * not implemented yet. Today the filter chain requires an authenticated user, and the principal's
 * id scopes the session read, as on {@code AnalyticsController}.
 */
@RestController
@RequestMapping("/api/v1/export")
@RequiredArgsConstructor
class ExportController {
  private final SessionExportService sessionExportService;
  private final MeasurementExportService measurementExportService;
  private final SessionTemplateService sessionTemplateService;
  private final SymptomExportService symptomExportService;
  private final SymptomReportGenerator symptomReportGenerator;
  private final ArchiveService archiveService;
  private final Clock clock;

  @GetMapping("/sessions")
  @Parameter(
      name = "format",
      in = ParameterIn.QUERY,
      required = true,
      description = ExportFormat.DESCRIPTION,
      schema = @Schema(type = "string"))
  @Parameter(
      name = "profile",
      in = ParameterIn.QUERY,
      description = ExportProfile.DESCRIPTION,
      schema = @Schema(type = "string"))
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
  void sessions(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    ExportCriteria criteria = ExportCriteria.from(request.getParameterMap());
    CurrentUser caller = CurrentUser.require(currentUser);
    UUID userId = caller.userId();
    response.setContentType(criteria.format().contentType());
    attach(
        response, "reprise-sessions-" + range(criteria.from(), criteria.to(), criteria.format()));
    sessionExportService.export(
        userId,
        caller.email(),
        criteria.format(),
        criteria.profile(),
        criteria.from(),
        criteria.to(),
        response.getOutputStream());
  }

  @GetMapping("/measurements")
  @Parameter(
      name = "format",
      in = ParameterIn.QUERY,
      required = true,
      description = ExportFormat.DESCRIPTION_WITHOUT_PDF,
      schema = @Schema(type = "string"))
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
  void measurements(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    MeasurementExportCriteria criteria = MeasurementExportCriteria.from(request.getParameterMap());
    UUID userId = CurrentUser.require(currentUser).userId();
    response.setContentType(criteria.format().contentType());
    attach(
        response,
        "reprise-measurements-" + range(criteria.from(), criteria.to(), criteria.format()));
    measurementExportService.export(
        userId, criteria.format(), criteria.from(), criteria.to(), response.getOutputStream());
  }

  @GetMapping("/symptoms")
  @Parameter(
      name = "format",
      in = ParameterIn.QUERY,
      required = true,
      description = ExportFormat.DESCRIPTION,
      schema = @Schema(type = "string"))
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
  void symptoms(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    SymptomExportCriteria criteria = SymptomExportCriteria.from(request.getParameterMap());
    UUID userId = CurrentUser.require(currentUser).userId();
    byte[] bytes =
        switch (criteria.format()) {
          case CSV, JSON ->
              symptomExportService.generateFlat(
                  userId, criteria.format(), criteria.from(), criteria.to());
          case PDF -> symptomReportGenerator.generate(userId, criteria.from(), criteria.to());
        };
    response.setContentType(criteria.format().contentType());
    attach(
        response, "reprise-symptoms-" + range(criteria.from(), criteria.to(), criteria.format()));
    response.getOutputStream().write(bytes);
  }

  @GetMapping("/archive")
  void archive(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    if (!request.getParameterMap().isEmpty()) {
      throw new InvalidRequestException("Archive accepts no query parameters");
    }
    byte[] bytes = archiveService.generate(CurrentUser.require(currentUser).userId());
    response.setContentType("application/zip");
    attach(
        response,
        "reprise-archive-" + LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC) + ".zip");
    response.getOutputStream().write(bytes);
  }

  @GetMapping("/sessions/template")
  @Parameter(
      name = "format",
      in = ParameterIn.QUERY,
      required = true,
      description = ExportFormat.DESCRIPTION_WITHOUT_PDF,
      schema = @Schema(type = "string"))
  void sessionTemplate(
      @AuthenticationPrincipal CurrentUser currentUser,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    CurrentUser.require(currentUser);
    SessionTemplateCriteria criteria = SessionTemplateCriteria.from(request.getParameterMap());
    response.setContentType(criteria.format().contentType());
    attach(response, "reprise-session-template." + criteria.format().extension());
    sessionTemplateService.write(criteria.format(), response.getOutputStream());
  }

  /**
   * The no-charset {@code filename} overload keeps the header the plain quoted ASCII form, {@code
   * attachment; filename="..."}; every name built here is ASCII.
   */
  private static void attach(HttpServletResponse response, String filename) {
    response.setHeader(
        HttpHeaders.CONTENT_DISPOSITION,
        ContentDisposition.attachment().filename(filename).build().toString());
  }

  private static String range(LocalDate from, LocalDate to, ExportFormat format) {
    return bound(from) + "_" + bound(to) + "." + format.extension();
  }

  private static String bound(LocalDate date) {
    return date == null ? "all" : date.toString();
  }
}
