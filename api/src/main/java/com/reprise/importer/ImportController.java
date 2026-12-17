package com.reprise.importer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.reprise.exception.InvalidRequestException;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.response.ImportPreviewResponse;
import com.reprise.importer.dto.response.ImportResultResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.UserProfileReader;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

/**
 * The first half of the two-step import: upload, see what it would do, decide.
 *
 * <p>{@code @RequestPart} rather than {@code @RequestParam} names a multipart part explicitly and
 * fails when it is absent; the project's rule against {@code @RequestParam} is about QUERY
 * parameters, where Spring drops an unrecognised name in silence. This endpoint takes none.
 *
 * <p>The endpoint table's {@code sessions:write} scope belongs to F-19 (v4); today the filter chain
 * requires an authenticated user and the principal's id scopes everything the preview reads.
 */
@RestController
@RequestMapping("/api/v1/import")
@RequiredArgsConstructor
class ImportController {

  private final ImportService importService;
  private final UserProfileReader profiles;

  /**
   * {@code timeZone} and {@code weightUnit} are the two things about a Strong or Hevy file that the
   * file cannot say; both are optional, and the account's own unit stands in for a missing one.
   */
  @PostMapping(path = "/sessions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  ImportPreviewResponse preview(
      @AuthenticationPrincipal CurrentUser currentUser,
      @RequestPart("file") MultipartFile file,
      @RequestPart(name = "timeZone", required = false) String timeZone,
      @RequestPart(name = "weightUnit", required = false) String weightUnit,
      @Parameter(
              description =
                  "Generic CSV only: exact file header to SUMMARY column name or 'ignore'."
                      + " Replaces aliases; omitted headers are ignored.",
              schema = @Schema(type = "object", additionalPropertiesSchema = String.class))
          @RequestPart(name = "columnMap", required = false)
          byte[] columnMap) {
    if (file == null || file.isEmpty()) {
      throw new InvalidRequestException("file is required");
    }
    UUID userId = CurrentUser.require(currentUser).userId();
    ImportContext context =
        ImportContext.from(timeZone, weightUnit, profiles.profile(userId).unitSystem());
    return importService.preview(userId, bytesOf(file), context, columnMap);
  }

  /**
   * The second half: the rows come back, and only now is anything written. The body is validated
   * and then distrusted -- every id in it is re-resolved against the principal.
   */
  @PostMapping(path = "/sessions/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
  ImportResultResponse confirm(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody ImportConfirmRequest request) {
    return importService.confirm(CurrentUser.require(currentUser).userId(), request);
  }

  private static byte[] bytesOf(MultipartFile file) {
    try {
      return file.getBytes();
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading the uploaded file", e);
    }
  }
}
