package com.reprise.importer;

import java.util.ArrayList;
import java.util.List;

/**
 * RFC 4180, read the way {@code CsvEncoder} writes: a field is quoted when it holds a comma, a
 * quote or a newline, and an embedded quote is doubled. Records end at CRLF or at a bare LF,
 * because a file that has been through a spreadsheet or a Linux editor comes back with either.
 *
 * <p>Each record carries the physical line it STARTS on, not the line it ends on: a quoted note
 * spanning three lines must not shift the number every later problem is reported against.
 */
final class CsvReader {

  private final String text;
  private final List<CsvRecord> records = new ArrayList<>();
  private final List<String> fields = new ArrayList<>();
  private final StringBuilder field = new StringBuilder();
  private boolean quoted;
  private boolean started;
  private int line = 1;
  private int recordLine = 1;
  private int index;

  private CsvReader(String text) {
    this.text = text.startsWith("﻿") ? text.substring(1) : text;
  }

  record CsvRecord(int line, List<String> fields) {}

  static List<CsvRecord> read(String content) {
    CsvReader reader = new CsvReader(content);
    reader.run();
    return reader.records;
  }

  private void run() {
    while (index < text.length()) {
      char c = text.charAt(index);
      started = true;
      if (quoted) {
        insideQuotes(c);
      } else {
        outsideQuotes(c);
      }
      index++;
    }
    if (started || !field.isEmpty()) {
      endRecord();
    }
  }

  private void insideQuotes(char c) {
    if (c == '"' && peek() == '"') {
      field.append('"');
      index++;
    } else if (c == '"') {
      quoted = false;
    } else {
      if (c == '\n') {
        line++;
      }
      field.append(c);
    }
  }

  private void outsideQuotes(char c) {
    if (c == '"' && field.isEmpty()) {
      quoted = true;
    } else if (c == ',') {
      endField();
    } else if (c == '\r' || c == '\n') {
      if (c == '\r' && peek() == '\n') {
        index++;
      }
      endRecord();
      line++;
      recordLine = line;
      started = false;
    } else {
      field.append(c);
    }
  }

  private void endField() {
    fields.add(field.toString());
    field.setLength(0);
  }

  private void endRecord() {
    endField();
    records.add(new CsvRecord(recordLine, List.copyOf(fields)));
    fields.clear();
  }

  private char peek() {
    return index + 1 < text.length() ? text.charAt(index + 1) : '\0';
  }
}
