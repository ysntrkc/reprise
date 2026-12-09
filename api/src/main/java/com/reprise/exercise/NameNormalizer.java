package com.reprise.exercise;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Derives {@code exercises.name_normalized}.
 *
 * <p>One piece of code produces both the stored value and the value a search query is folded with,
 * because the two must agree exactly: a mismatch does not raise anything, it just returns no rows.
 *
 * <p>{@link Locale#ROOT} is not a detail. This deployment's default zone is Europe/Istanbul, and in
 * a Turkish locale {@code "I".toLowerCase()} is {@code "ı"} — so a default-locale fold would
 * normalise every name containing an I differently depending on where the JVM thinks it is.
 *
 * <p>The decomposition stays {@link Normalizer.Form#NFD}. NFKD would also fold the separators
 * below, but it folds ligatures, superscripts and much else with them — a far larger change to what
 * counts as the same name than anything here calls for.
 */
final class NameNormalizer {

  private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

  /**
   * {@code (?U)} is load-bearing: without it {@code \s} is the six ASCII characters only, so a name
   * pasted from a web page keeps its U+00A0 and stops being equal to the same name typed with a
   * space — invisibly, since the two render identically. {@code idx_exercises_owner_name} compares
   * for equality, so one owner could hold two live rows nobody can tell apart. Preferred over
   * {@code [\s\p{Z}]} because it is a strict superset: it adds U+0085 NEL, which is whitespace but
   * not a separator, and misses nothing that class catches.
   */
  private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

  private NameNormalizer() {}

  static String normalize(String name) {
    String decomposed = Normalizer.normalize(name, Normalizer.Form.NFD);
    String folded = COMBINING_MARKS.matcher(decomposed).replaceAll("");
    String collapsed = WHITESPACE.matcher(folded).replaceAll(" ").trim();
    if (collapsed.isEmpty()) {
      throw new IllegalArgumentException("name must not normalise to nothing");
    }
    return collapsed.toLowerCase(Locale.ROOT);
  }
}
