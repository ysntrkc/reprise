package com.reprise.importer.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.reprise.session.dto.response.SessionExportRow;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What an uploaded file would become, before anything is written.
 *
 * <p>It carries no id and names no server-side store, because there is none: the rows go back to
 * the client and come back on the confirm call. The preview is therefore <b>advisory rather than a
 * guarantee</b> -- a client may alter the rows between the two calls. That is not a gap, because
 * confirm re-validates ownership and shape and trusts nothing it is handed, but this contract does
 * not claim "what you saw is what is written".
 *
 * <p>{@code mappedColumns} and {@code ignoredColumns} are in the file's own spelling, so the client
 * can quote the user's header back to them.
 */
public record ImportPreviewResponse(
    String profile,
    boolean foreign,
    int rowCount,
    List<String> mappedColumns,
    List<String> ignoredColumns,
    List<SessionExportRow> rows,
    List<UnresolvedName> unresolvedNames,
    List<ImportProblem> problems,
    List<ImportNotice> notices,
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @Schema(description = "Generic foreign CSV only. Headers appear in file order.")
        List<ImportColumnPreview> columns,
    @Schema(
            description =
                "True if a generic CSV map lacks the date, exercise name or all measures."
                    + " No rows are returned until those columns are mapped.")
        boolean needsColumnMap) {

  public ImportPreviewResponse {
    mappedColumns = List.copyOf(mappedColumns);
    ignoredColumns = List.copyOf(ignoredColumns);
    rows = List.copyOf(rows);
    unresolvedNames = List.copyOf(unresolvedNames);
    problems = List.copyOf(problems);
    notices = List.copyOf(notices);
    columns = columns == null ? List.of() : List.copyOf(columns);
  }
}
