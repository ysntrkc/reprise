package com.reprise.exercise.catalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Converts wger's {@code description_source} (Markdown) into plain paragraphs (spec §5.3).
 *
 * <p>Reprise reads {@code description_source} rather than the HTML {@code description} because
 * wger's HTML description contains uncurated markup and formatting fragments. The catalogue shows
 * plain instructional steps rather than rich text, so any Markdown formatting (links, headings,
 * lists, emphasis, and HTML tags) is stripped to plain text. Common HTML entities (such as {@code
 * &nbsp;}, quotes, angle brackets, and ampersands) are decoded to their plain-text characters.
 *
 * <p>Text is split into blocks on blank lines. Inside each block, every line whose stripped text
 * starts with a list marker ({@code -}, {@code *}, {@code +}, or digits followed by a period and
 * whitespace) starts a new instruction element, while lines without a marker (including wrapped or
 * indented continuation lines) continue the preceding element. This preserves individual list items
 * because wger frequently writes numbered or bulleted exercise steps one per line without blank
 * lines between them.
 */
final class MarkdownText {

  private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n\\s*\\n");
  private static final Pattern LIST_MARKER = Pattern.compile("^(?:[-*+]|\\d+\\.)\\s+");
  private static final Pattern LEADING_MARKER =
      Pattern.compile("^(?:#{1,6}\\s+|[-*+]\\s+|\\d+\\.\\s+)");
  private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)]\\([^)]*\\)");
  private static final Pattern TAG = Pattern.compile("<[^>]+>");
  private static final Pattern STRONG = Pattern.compile("(\\*\\*|__)(.+?)\\1");
  private static final Pattern EMPHASIS =
      Pattern.compile("(?<![\\w*])([*_])(?=\\S)(.+?)(?<=\\S)\\1(?![\\w*])");
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  private MarkdownText() {}

  static List<String> paragraphs(String markdown) {
    if (markdown == null) {
      return List.of();
    }
    String text = markdown.replace(' ', ' ').replace("\r\n", "\n").replace('\r', '\n');
    return Arrays.stream(PARAGRAPH_BREAK.split(text))
        .flatMap(block -> elements(block).stream())
        .map(MarkdownText::plain)
        .filter(paragraph -> !paragraph.isEmpty())
        .toList();
  }

  private static List<String> elements(String block) {
    List<String> items = new ArrayList<>();
    for (String line : block.split("\n")) {
      String stripped = line.strip();
      if (stripped.isEmpty()) {
        continue;
      }
      if (LIST_MARKER.matcher(stripped).find()) {
        items.add(stripped);
      } else if (items.isEmpty()) {
        items.add(stripped);
      } else {
        int lastIndex = items.size() - 1;
        items.set(lastIndex, items.get(lastIndex) + " " + stripped);
      }
    }
    return items;
  }

  private static String plain(String paragraph) {
    String text = WHITESPACE.matcher(paragraph).replaceAll(" ").strip();
    text = LEADING_MARKER.matcher(text).replaceFirst("");
    text = LINK.matcher(text).replaceAll("$1");
    text = TAG.matcher(text).replaceAll("");
    text = decodeEntities(text);
    text = STRONG.matcher(text).replaceAll("$2");
    text = EMPHASIS.matcher(text).replaceAll("$2");
    return WHITESPACE.matcher(text).replaceAll(" ").strip();
  }

  private static String decodeEntities(String text) {
    return text.replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&");
  }
}
