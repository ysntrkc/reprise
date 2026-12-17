package com.reprise.importer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/** An explicit map covers only the named headers; omitted or ignored headers have no target. */
final class CsvColumnMap {

  private static final Set<String> TARGETS =
      ExportProfile.SUMMARY.columns().stream()
          .map(ExportColumn::header)
          .collect(Collectors.toSet());
  private static final ObjectReader READER =
      JsonMapper.shared()
          .reader()
          .with(
              DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
              DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

  private CsvColumnMap() {}

  static Map<String, String> read(byte[] json, List<String> header) {
    Set<String> sources = Set.copyOf(header);
    Map<String, String> byHeader = new LinkedHashMap<>();
    Map<String, String> byTarget = new LinkedHashMap<>();
    for (var property : object(json).properties()) {
      String source = property.getKey();
      String target = targetOf(source, property.getValue(), sources);
      if (target == null) {
        continue;
      }
      String other = byTarget.putIfAbsent(target, source);
      if (other != null) {
        throw new InvalidRequestException(
            "File headers \"%s\" and \"%s\" both map to \"%s\"".formatted(other, source, target));
      }
      if (Collections.frequency(header, source) > 1) {
        throw new InvalidRequestException(
            "File header \"%s\" occurs more than once".formatted(source));
      }
      byHeader.put(source, target);
    }
    return byHeader;
  }

  private static String targetOf(String header, JsonNode value, Set<String> sources) {
    if (!sources.contains(header)) {
      throw new InvalidRequestException(
          "Unknown file header \"%s\" in columnMap".formatted(header));
    }
    if (!value.isString()) {
      throw new InvalidRequestException(
          "Expected a string target for file header \"%s\"".formatted(header));
    }
    String target = value.asString();
    if (target.equals("ignore")) {
      return null;
    }
    if (!TARGETS.contains(target)) {
      throw new InvalidRequestException(
          "Unknown SUMMARY column \"%s\" for file header \"%s\"".formatted(target, header));
    }
    return target;
  }

  private static JsonNode object(byte[] json) {
    try {
      JsonNode node = READER.readTree(json);
      if (node.isObject()) {
        return node;
      }
    } catch (JacksonException e) {
      throw new InvalidRequestException("columnMap must be a JSON object with unique keys");
    }
    throw new InvalidRequestException("columnMap must be a JSON object");
  }
}
