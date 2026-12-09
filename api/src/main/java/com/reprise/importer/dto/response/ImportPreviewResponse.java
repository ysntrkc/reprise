package com.reprise.importer.dto.response;

import java.util.List;

import com.reprise.session.dto.response.SessionExportRow;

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
 * can quote the user's header back to them; they are empty for a file of ours, which has no column
 * we did not understand.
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
    List<ImportNotice> notices) {

  public ImportPreviewResponse {
    mappedColumns = List.copyOf(mappedColumns);
    ignoredColumns = List.copyOf(ignoredColumns);
    rows = List.copyOf(rows);
    unresolvedNames = List.copyOf(unresolvedNames);
    problems = List.copyOf(problems);
    notices = List.copyOf(notices);
  }
}
