package com.reprise.importer;

/**
 * Which app's export a foreign CSV is. {@code GENERIC} is every other file, read through the global
 * alias table; the other dialects have their own columns, units and date spellings, rewritten by
 * {@link ForeignDialect}.
 */
enum Dialect {
  GENERIC,
  STRONG,
  HEVY,
  FITNESS_SHEET
}
