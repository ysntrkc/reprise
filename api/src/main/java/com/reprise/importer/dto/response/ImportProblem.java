package com.reprise.importer.dto.response;

/**
 * One thing wrong with one record. {@code line} is the file's line for a CSV upload and the row's
 * position in the file for a JSON one, which has no line to point a user at. A problem never stops
 * the file: the user is told, and the rest of their history still arrives.
 */
public record ImportProblem(int line, String message) {}
