package com.reprise.importer.dto.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import com.reprise.session.dto.response.SessionExportRow;

/**
 * The rows the preview returned, back again, with a decision for each name it could not resolve.
 *
 * <p>The rows travel through the client because no preview is stored server-side. The client may
 * therefore have altered them, which is why every id in here is re-checked against the principal
 * and nothing in here is trusted.
 */
public record ImportConfirmRequest(
    @NotEmpty @Size(min = 1, max = MAX_ROWS) List<SessionExportRow> rows,
    @Valid List<NameDecision> decisions) {

  /**
   * One row is one logged set, so this is over nine years at a hundred sets a week. A bound on one
   * request, not on history: a longer file is imported in parts.
   */
  public static final int MAX_ROWS = 50_000;

  public ImportConfirmRequest {
    rows = rows == null ? List.of() : List.copyOf(rows);
    decisions = decisions == null ? List.of() : List.copyOf(decisions);
  }
}
