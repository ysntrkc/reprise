package com.reprise.importer;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.Validator;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exception.ForbiddenOperationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exercise.CustomExerciseCreator;
import com.reprise.exercise.ExerciseSuggester;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportPreviewResponse;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.importer.dto.response.ImportResultResponse;
import com.reprise.importer.dto.response.UnresolvedName;
import com.reprise.session.SessionImportWriter;
import com.reprise.session.SessionImportWriter.ImportOutcome;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.response.SessionExportRow;

import lombok.RequiredArgsConstructor;

/**
 * Reads an upload and says what it would become. <b>Writes nothing.</b>
 *
 * <p>The format is decided by what the file starts with rather than by its name: a file renamed on
 * the way here is still the bytes it was, and a name is the one thing about an upload nobody
 * validates.
 */
@Service
@RequiredArgsConstructor
class ImportService {

  /**
   * How many catalogue suggestions a preview shows for one unresolved name: enough for the user to
   * recognise the right one, few enough that the preview does not become a search results page. A
   * name that matches nothing yields none, and the confirm step then offers to create it. The
   * matching itself is the catalogue's; only this number lives with the import.
   */
  static final int MAX_SUGGESTIONS = 5;

  private final CsvSessionParser csvParser;
  private final JsonSessionParser jsonParser;
  private final ExerciseSuggester suggester;
  private final ExerciseVisibility visibility;
  private final ImportOwnershipGuard guard;
  private final SessionImportWriter sessionImportWriter;
  private final CustomExerciseCreator exerciseCreator;
  private final Validator validator;
  private final Clock clock;

  ImportPreviewResponse preview(UUID userId, byte[] content) {
    return preview(userId, content, ImportContext.DEFAULT);
  }

  ImportPreviewResponse preview(UUID userId, byte[] content, ImportContext context) {
    if (content == null || content.length == 0) {
      throw new InvalidRequestException("the uploaded file is empty");
    }
    ParsedFile parsed = parse(content, context);
    return new ImportPreviewResponse(
        parsed.detected().profile().name(),
        parsed.detected().foreign(),
        parsed.rows().size(),
        parsed.detected().mappedColumns(),
        parsed.detected().ignoredColumns(),
        parsed.rows(),
        unresolved(userId, parsed.rows()),
        problems(parsed),
        notices(userId, parsed));
  }

  /**
   * Parse problems first, then what confirm's own Bean Validation would refuse. Advisory: nothing
   * here stops a confirm, which validates again on its own.
   */
  private List<ImportProblem> problems(ParsedFile parsed) {
    List<ImportProblem> problems = new ArrayList<>(parsed.problems());
    problems.addAll(ImportValidation.of(parsed, validator));
    return List.copyOf(problems);
  }

  /**
   * The row-level notices, plus one for each session the writer says confirm would refuse under
   * BR-03. The requests asked about are the ones confirm builds, through {@link #sessionRequests}
   * -- the rows are taken as they stand, exercise names unresolved, because the rule reads only a
   * session's status and completion time.
   */
  private List<ImportNotice> notices(UUID userId, ParsedFile parsed) {
    List<SessionExportRow> rows = parsed.rows();
    List<ImportNotice> notices = new ArrayList<>(parsed.notices());
    notices.addAll(ImportNotices.of(rows));
    List<CreateSessionRequest> requests =
        sessionRequests(rows.stream().map(row -> new ResolvedRow(row, row.exerciseId())).toList());
    Set<UUID> refused = sessionImportWriter.replaceRefusals(userId, requests);
    for (CreateSessionRequest request : requests) {
      // A session with no date is already reported as a parse problem, and confirm refuses it for
      // that before BR-03 is asked, as ImportNotices.of skips it too.
      if (request.id() != null && request.performedOn() != null && refused.contains(request.id())) {
        notices.add(new ImportNotice(request.performedOn(), ImportNotices.REPLACE_REFUSED));
      }
    }
    return List.copyOf(notices);
  }

  /**
   * Writes the rows the client sends back. Nothing here trusts the preview: ownership is re-checked
   * at all three levels first, and a session id that already names one of the caller's sessions is
   * REPLACED rather than added, so importing the same file twice does not duplicate it.
   *
   * <p>One transaction. The ownership check runs inside it and before any write, so a payload that
   * turns out to carry a foreign id leaves nothing behind.
   */
  @Transactional
  ImportResultResponse confirm(UUID userId, ImportConfirmRequest request) {
    guard.require(userId, request.rows());
    Map<String, NameDecision> decisions = decisionsByName(request.decisions());
    Set<UUID> visibleIds = visibleExerciseIds(userId, request.rows());

    List<ResolvedRow> kept = new ArrayList<>();
    Map<String, UUID> created = new LinkedHashMap<>();
    int skipped = 0;
    for (SessionExportRow row : request.rows()) {
      UUID own =
          row.exerciseId() != null && visibleIds.contains(row.exerciseId())
              ? row.exerciseId()
              : null;
      if (own != null) {
        kept.add(new ResolvedRow(row, own));
        continue;
      }
      NameDecision decision = decisions.get(row.exerciseName());
      if (decision != null && decision.action() == NameAction.SKIP) {
        skipped++;
        continue;
      }
      if (decision == null && carriesAName(row)) {
        throw new InvalidRequestException(
            "no decision was sent for the unresolved exercise \"" + row.exerciseName() + "\"");
      }
      kept.add(new ResolvedRow(row, resolve(userId, decision, created)));
    }
    return write(userId, kept, skipped, created.values());
  }

  /**
   * A row that names an exercise, as opposed to one of the empty rows a session with nothing logged
   * under it produces -- those carry no name, resolve to nothing, and are not a question anyone was
   * asked.
   */
  private static boolean carriesAName(SessionExportRow row) {
    return row.exerciseName() != null && !row.exerciseName().isBlank();
  }

  /**
   * LINK uses an id the caller may reference; CREATE mints one exercise per name, not per row.
   *
   * <p><b>A name with no decision is refused</b>, as the endpoint's contract says it is. Keeping
   * the row as free text instead would be a fourth outcome beside the three the preview offers, and
   * a caller that is not the screen -- an MCP client, a script -- could import a year of history in
   * which every exercise is an unlinked string that matches nothing, without ever being told. The
   * preview asked the question; the confirm requires the answer.
   */
  private UUID resolve(UUID userId, NameDecision decision, Map<String, UUID> created) {
    if (decision == null) {
      return null;
    }
    return switch (decision.action()) {
      case LINK -> requireVisible(userId, decision);
      case CREATE ->
          created.computeIfAbsent(
              decision.name(), name -> exerciseCreator.createCustom(userId, name));
      case SKIP -> null;
    };
  }

  private UUID requireVisible(UUID userId, NameDecision decision) {
    if (decision.exerciseId() == null) {
      throw new InvalidRequestException("a LINK decision needs an exerciseId");
    }
    if (visibility.visibleIds(userId, List.of(decision.exerciseId())).isEmpty()) {
      throw new ForbiddenOperationException("that exercise does not belong to this account");
    }
    return decision.exerciseId();
  }

  private ImportResultResponse write(
      UUID userId, List<ResolvedRow> rows, int skipped, Collection<UUID> createdExercises) {
    Instant since = clock.instant(); // before the first session is stamped
    int created = 0;
    int updated = 0;
    for (CreateSessionRequest request : sessionRequests(rows)) {
      ImportOutcome outcome = sessionImportWriter.upsert(userId, request);
      if (outcome == ImportOutcome.UPDATED) {
        updated++;
      } else {
        created++;
      }
    }
    // Last write: a long confirm must not leave its early rows stamped behind a pull's cursor.
    sessionImportWriter.restampSince(userId, since);
    exerciseCreator.restamp(userId, createdExercises);
    return new ImportResultResponse(created, updated, skipped);
  }

  /** One write request per session in the file: the one grouping preview and confirm share. */
  private static List<CreateSessionRequest> sessionRequests(List<ResolvedRow> rows) {
    Map<String, List<ResolvedRow>> sessions = new LinkedHashMap<>();
    for (ResolvedRow row : rows) {
      sessions
          .computeIfAbsent(ImportGrouping.sessionKey(row.row()), key -> new ArrayList<>())
          .add(row);
    }
    return sessions.values().stream()
        .map(group -> ImportWriteBuilder.create(group.get(0).row().sessionId(), group))
        .toList();
  }

  private static Map<String, NameDecision> decisionsByName(List<NameDecision> decisions) {
    Map<String, NameDecision> byName = new LinkedHashMap<>();
    for (NameDecision decision : decisions) {
      byName.put(decision.name(), decision);
    }
    return byName;
  }

  private Set<UUID> visibleExerciseIds(UUID userId, List<SessionExportRow> rows) {
    Set<UUID> claimed =
        rows.stream()
            .map(SessionExportRow::exerciseId)
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    return claimed.isEmpty() ? Set.of() : visibility.visibleIds(userId, claimed);
  }

  private ParsedFile parse(byte[] content, ImportContext context) {
    return looksLikeJson(content)
        ? jsonParser.parse(new ByteArrayInputStream(content))
        : csvParser.parse(new ByteArrayInputStream(content), context);
  }

  /** The first character that is not whitespace or a byte-order mark. */
  private static boolean looksLikeJson(byte[] content) {
    String head = new String(content, 0, Math.min(content.length, 16), StandardCharsets.UTF_8);
    for (int i = 0; i < head.length(); i++) {
      char c = head.charAt(i);
      if (c == '﻿' || Character.isWhitespace(c)) {
        continue;
      }
      return c == '{' || c == '[';
    }
    return false;
  }

  /**
   * Every distinct exercise name whose row does not already point at an exercise this user may
   * reference, with the catalogue's suggestions for it.
   *
   * <p>An id is not enough on its own: a row can carry the id of an exercise that was deleted since
   * the export, or one belonging to somebody else entirely, and both must land here rather than be
   * written on the strength of the id being present.
   */
  private List<UnresolvedName> unresolved(UUID userId, List<SessionExportRow> rows) {
    Set<UUID> visible = visibleExerciseIds(userId, rows);
    Map<String, UnresolvedName> byName = new LinkedHashMap<>();
    for (SessionExportRow row : rows) {
      if (row.exerciseId() != null && visible.contains(row.exerciseId())) {
        continue;
      }
      String name = row.exerciseName();
      if (name == null || name.isBlank()) {
        continue;
      }
      byName.computeIfAbsent(
          name, n -> new UnresolvedName(n, suggester.suggest(userId, n, MAX_SUGGESTIONS)));
    }
    return new ArrayList<>(byName.values());
  }
}
