package com.reprise.importer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Runs the write path's Bean Validation over the requests a preview's rows would become, and names
 * each violation by session day, source row and field path. Advisory and side-effect free: confirm
 * validates again by itself and never reads this.
 *
 * <p>The source row of a violation comes from structure, not from parsing text: the request's paths
 * ({@code exercises[1].sets[0].reps}) are mapped back to the rows that built each level, so a set
 * violation names that set's own row, an exercise-target violation the exercise's first row, and a
 * session-level one the session's first row.
 */
final class ImportValidation {

  private ImportValidation() {}

  private record PositionedRow(SessionExportRow row, int line) {}

  static List<ImportProblem> of(ParsedFile parsed, Validator validator) {
    Map<ImportGrouping.SessionKey, List<PositionedRow>> groups = new LinkedHashMap<>();
    for (int i = 0; i < parsed.rows().size(); i++) {
      SessionExportRow row = parsed.rows().get(i);
      groups
          .computeIfAbsent(ImportGrouping.sessionKey(row), key -> new ArrayList<>())
          .add(new PositionedRow(row, parsed.rowLines().get(i)));
    }
    return groups.values().stream()
        .flatMap(group -> problemsFor(group, validator).stream())
        .toList();
  }

  private static List<ImportProblem> problemsFor(
      List<PositionedRow> positioned, Validator validator) {
    List<ResolvedRow> group =
        positioned.stream().map(p -> new ResolvedRow(p.row(), p.row().exerciseId())).toList();
    CreateSessionRequest request =
        ImportWriteBuilder.create(group.get(0).row().sessionId(), null, group);
    Map<String, Integer> origins = originsFor(positioned);
    return validator.validate(request).stream()
        .sorted(
            Comparator.comparing(
                    (ConstraintViolation<CreateSessionRequest> v) -> v.getPropertyPath().toString())
                .thenComparing(ConstraintViolation::getMessage))
        .map(v -> problem(request, v, origins))
        .toList();
  }

  private static ImportProblem problem(
      CreateSessionRequest request,
      ConstraintViolation<CreateSessionRequest> violation,
      Map<String, Integer> origins) {
    String field = violation.getPropertyPath().toString();
    int line = sourceLineFor(field, origins);
    return new ImportProblem(
        line,
        "Session "
            + (request.performedOn() == null ? "(no date)" : request.performedOn())
            + ", row "
            + line
            + ": "
            + field
            + " "
            + violation.getMessage());
  }

  /** Structural path prefix to the source line of the row that contributed that level. */
  private static Map<String, Integer> originsFor(List<PositionedRow> rows) {
    Map<String, List<PositionedRow>> exercises = new LinkedHashMap<>();
    for (PositionedRow row : rows) {
      if (!ImportWriteBuilder.carriesNoExercise(row.row())) {
        exercises
            .computeIfAbsent(ImportGrouping.exerciseKey(row.row()), key -> new ArrayList<>())
            .add(row);
      }
    }
    Map<String, Integer> origins = new LinkedHashMap<>();
    origins.put("", rows.get(0).line());
    int exerciseIndex = 0;
    for (List<PositionedRow> exercise : exercises.values()) {
      String prefix = "exercises[" + exerciseIndex++ + "]";
      origins.put(prefix, exercise.get(0).line());
      int setIndex = 0;
      for (PositionedRow row : exercise) {
        if (!ImportWriteBuilder.carriesNoSet(row.row())) {
          origins.put(prefix + ".sets[" + setIndex++ + "]", row.line());
        }
      }
    }
    return origins;
  }

  private static int sourceLineFor(String field, Map<String, Integer> origins) {
    return origins.entrySet().stream()
        .filter(
            e ->
                e.getKey().isEmpty()
                    || field.equals(e.getKey())
                    || field.startsWith(e.getKey() + "."))
        .max(Comparator.comparingInt(e -> e.getKey().length()))
        .orElseThrow()
        .getValue();
  }
}
