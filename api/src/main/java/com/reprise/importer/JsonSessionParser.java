package com.reprise.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;
import com.reprise.export.dto.response.ExportEnvelope;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.response.SessionExportRow;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads an uploaded JSON envelope back into export rows, flattening {@code
 * sessions[].exercises[].sets[]} into the one-row-per-set shape the rest of the import works in. A
 * session with no exercises still yields a row, and so does an exercise with no sets: an empty
 * session is a fact about the user's history, not an absence of one.
 *
 * <p>Only our own envelope is accepted. A JSON file from another application has no agreed shape to
 * map, so the foreign path is CSV's alone -- and an unknown {@code schemaVersion} is refused rather
 * than parsed hopefully, because that field exists precisely so a later shape change is caught here
 * instead of becoming a silently mis-read row.
 *
 * <p>{@link ImportProblem#line()} counts rows here rather than lines: a JSON document has no line a
 * user could be pointed at, so a problem names the row's position in the file.
 */
@Component
class JsonSessionParser {

  private static final String EXERCISES = "exercises";
  private static final String SETS = "sets";
  private static final String TARGET_SET_REPS = "targetSetReps";
  private static final int MAX_PLAN_SETS = 100;
  private static final int MAX_PLAN_TARGET = 20;

  private static final Map<String, ExportColumn> BY_HEADER =
      Stream.of(ExportColumn.values())
          .collect(Collectors.toMap(ExportColumn::header, Function.identity()));

  private final ObjectMapper mapper;

  JsonSessionParser(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  /** The first character that is not whitespace or a byte-order mark. */
  static boolean looksLikeJson(byte[] content) {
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

  ParsedFile parse(InputStream in) {
    try {
      return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading the uploaded file", e);
    }
  }

  ParsedFile parse(String content) {
    JsonNode root = readTree(content);
    ExportProfile profile = requireEnvelope(root);
    Reading reading = new Reading();
    for (JsonNode session : root.path("sessions")) {
      reading.readSession(session);
    }
    return new ParsedFile(
        new DetectedProfile(
            profile, false, List.copyOf(reading.mapped), List.copyOf(reading.ignored)),
        reading.rows,
        reading.problems,
        reading.rowLines);
  }

  private JsonNode readTree(String content) {
    try {
      return mapper.readTree(content);
    } catch (JacksonException e) {
      throw new InvalidRequestException("the uploaded file is not valid JSON");
    }
  }

  /**
   * @return the profile the envelope declares.
   */
  private static ExportProfile requireEnvelope(JsonNode root) {
    if (!root.isObject() || !root.has("schemaVersion")) {
      throw new InvalidRequestException(
          "the uploaded file is not a Reprise export: it carries no schemaVersion");
    }
    int version = root.get("schemaVersion").asInt();
    if (version != ExportEnvelope.CURRENT_SCHEMA_VERSION) {
      throw new InvalidRequestException(
          "schemaVersion "
              + version
              + " is not one this version can read (expected "
              + ExportEnvelope.CURRENT_SCHEMA_VERSION
              + ")");
    }
    return ExportProfile.from(root.path("profile").asString(null));
  }

  private static boolean isPlanTarget(JsonNode target) {
    return target.isString()
        && !target.asString().isBlank()
        && target.asString().length() <= MAX_PLAN_TARGET;
  }

  /** One pass over one file: the rows it yields, and what it understood along the way. */
  private static final class Reading {
    private final List<SessionExportRow> rows = new ArrayList<>();
    private final List<Integer> rowLines = new ArrayList<>();
    private final List<ImportProblem> problems = new ArrayList<>();
    private final Set<String> mapped = new LinkedHashSet<>();
    private final Set<String> ignored = new LinkedHashSet<>();

    private void readSession(JsonNode session) {
      Map<String, String> cells = cellsOf(session);
      JsonNode exercises = session.path(EXERCISES);
      if (exercises.isEmpty()) {
        emit(cells, null);
        return;
      }
      for (JsonNode exercise : exercises) {
        readExercise(cells, exercise);
      }
    }

    private void readExercise(Map<String, String> sessionCells, JsonNode exercise) {
      Map<String, String> cells = new LinkedHashMap<>(sessionCells);
      cells.putAll(cellsOf(exercise));
      String[] plan = planOf(exercise);
      JsonNode sets = exercise.path(SETS);
      if (sets.isEmpty()) {
        emit(cells, plan);
        return;
      }
      for (JsonNode set : sets) {
        Map<String, String> setCells = new LinkedHashMap<>(cells);
        setCells.putAll(cellsOf(set));
        emit(setCells, plan);
      }
    }

    /**
     * The session's frozen per-set rep plan: an array, so it has no CSV column and is read here
     * rather than as a cell. One that cannot be read is reported against the exercise's first row
     * and dropped; the sets still arrive.
     */
    private String[] planOf(JsonNode exercise) {
      JsonNode plan = exercise.path(TARGET_SET_REPS);
      if (plan.isMissingNode() || plan.isNull()) {
        return null;
      }
      if (plan.isArray()
          && !plan.isEmpty()
          && plan.size() <= MAX_PLAN_SETS
          && plan.valueStream().allMatch(JsonSessionParser::isPlanTarget)) {
        return plan.valueStream().map(JsonNode::asString).toArray(String[]::new);
      }
      problems.add(
          new ImportProblem(
              rows.size() + 1,
              TARGET_SET_REPS
                  + " is not a list of 1 to 100 rep targets of at most 20 characters; the"
                  + " exercise is imported without its per-set plan"));
      return null;
    }

    private void emit(Map<String, String> cells, String[] plan) {
      rows.add(ExportRowAssembler.assemble(new RowCells(cells, rows.size() + 1, problems), plan));
      rowLines.add(rows.size());
    }

    /** Values only: the two nesting keys are structure, and anything we do not know is reported. */
    private Map<String, String> cellsOf(JsonNode node) {
      Map<String, String> cells = new LinkedHashMap<>();
      node.propertyStream()
          .forEach(
              property -> {
                String name = property.getKey();
                JsonNode value = property.getValue();
                if (EXERCISES.equals(name) || SETS.equals(name)) {
                  return;
                }
                if (TARGET_SET_REPS.equals(name)) {
                  mapped.add(name);
                  return;
                }
                if (!BY_HEADER.containsKey(name) || !value.isValueNode()) {
                  ignored.add(name);
                  return;
                }
                mapped.add(name);
                cells.put(name, value.isNull() ? "" : value.asString());
              });
      return cells;
    }
  }
}
