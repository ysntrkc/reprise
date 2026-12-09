package com.reprise;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Guards global constraint 9 — <b>nothing reads the ambient system clock; time arrives through an
 * injected {@code java.time.Clock}</b> — across <b>both</b> source trees. The constraint is written
 * without qualification, so it binds tests as hard as it binds production code, and on this branch
 * it was broken and repaired four separate times. Every one of those was caught by a human reading
 * a diff; none by the build. This is the build catching it.
 *
 * <p>The defect the constraint prevents is not a wrong answer, it is an untestable one. A service
 * that calls the system clock cannot be pinned, so its expiry, rotation and rate-limit windows can
 * only be tested by sleeping or by asserting something weaker than the rule. Worse, in a test the
 * same call reads a clock that has already moved past the frozen one the subject was given, so the
 * assertion drifts and the failure surfaces months later on a slow CI box.
 *
 * <h2>Why a source scan, and how a call is told from a mention</h2>
 *
 * <p>Seven files in this repository name {@code Instant.now()} in javadoc or a comment, several of
 * them to explain this very constraint, and two integration tests embed PostgreSQL's {@code now()}
 * in a SQL string. A substring scan reds on all nine. So the scan first <b>blanks every comment,
 * string literal, character literal and text block</b>, replacing them space-for-space and
 * newline-for-newline, and only then matches. What remains is code, so:
 *
 * <ul>
 *   <li><b>A mention cannot red it.</b> Prose and literals are gone before the first regex runs.
 *       That is a property of the blanker, not of the current corpus, and {@code
 *       should_stayGreen_when_theBannedTextAppearsOnlyInProse()} pins it with synthetic sources so
 *       it keeps holding after the seven real mentions are edited away.
 *   <li><b>A call cannot hide in prose.</b> A commented-out call is not a call; a real one is not a
 *       comment. There is no third thing.
 * </ul>
 *
 * <h2>What is banned, and what deliberately is not</h2>
 *
 * <p>{@code Instant.now()} is one spelling of the defect, not the defect. Every {@code java.time}
 * type has a no-argument {@code now()} that reads the system clock, {@code
 * System.currentTimeMillis()} reads the same clock in a different unit, and {@code new Date()} and
 * {@code Calendar.getInstance()} read it through the legacy API. All are banned. So is {@code
 * Instant::now} as a method reference and any {@code import static …now}, which are the two ways a
 * call escapes a scan looking for a qualified name.
 *
 * <p>The {@code now(Clock)} overloads are banned too, even though they are correct. {@code
 * Instant.now(clock)} <i>is</i> {@code clock.instant()} — the JDK method is a one-line delegation —
 * but leaving it legal costs the guard its only mechanical rule and buys nothing: telling {@code
 * now(clock)} from {@code now(someZoneId)} needs the argument's type, which a text scan does not
 * have, and {@code now(ZoneId)} reads the system clock. Rather than guess, the guard bans the token
 * and the codebase spells it one way. {@code JpaConfig} was the single call site and now reads
 * {@code clock.instant()}.
 *
 * <p><b>{@code System.nanoTime()} is not banned</b>, and must not be. It is a monotonic interval
 * source with no epoch and no zone — it names no instant, so no {@code Clock} could supply it and
 * freezing one would not affect it. {@code CachingCredentialsChangeTracker} feeds it to a Caffeine
 * {@code Ticker} and {@code AccountRateLimitIT} measures elapsed time with it, both on purpose.
 * Banning it would push those toward a wall clock, which is the defect this file exists to prevent.
 * {@code Clock.fixed} and {@code Clock.offset} are likewise fine: they are how a test pins time.
 *
 * <h2>Exemptions</h2>
 *
 * <p>Two calls survive, both pinned by full relative path in {@link #RULES}:
 *
 * <ul>
 *   <li>{@code JpaConfig} calls {@code Clock.systemUTC()} — it is the {@code @Bean} that defines
 *       the injected clock, so it is where the ambient clock is <i>supposed</i> to enter.
 *   <li>{@code UuidV7} calls {@code System.currentTimeMillis()} — a UUIDv7 embeds a millisecond
 *       timestamp for index locality, the generator is a static utility with nothing to inject
 *       into, and {@code generate(long)} already exists so tests can pin the timestamp.
 * </ul>
 *
 * <p>An exemption cannot be added silently: it is a field of a rule in this file, not an annotation
 * or a magic comment in the offending source, so adding one is a diff to the guard itself. Nor can
 * one go stale — {@code should_keepEveryDeclaredExemptionLive_when_sourcesAreScanned()} fails if a
 * declared exemption stops matching anything, which is what a rename, a move or a refactor that
 * removed the call would do.
 *
 * <p>Known limits, measured rather than supposed: the scan cannot see a clock read reached by
 * reflection, one hidden behind a third-party helper, or SQL {@code now()} evaluated by the
 * database (which {@code LoginPasswordChangeRaceIT} uses deliberately). A local variable whose name
 * contains "clock" is not consulted, because arguments are not inspected at all.
 */
class AmbientClockGuardTest {

  private static final List<Path> SOURCE_ROOTS =
      List.of(Path.of("src/main/java/com/reprise"), Path.of("src/test/java/com/reprise"));

  /**
   * The corpus is 81 main and 79 test files. Those numbers are a sense of scale and nothing asserts
   * them, so they go stale quietly — this pair was two behind by the end of the sub-project before.
   * What is asserted is the floor, well under either, which catches the scan resolving to the wrong
   * directory, a tree that moved, or a walk that silently returned nothing — the failure modes that
   * would let every assertion below pass while checking nothing.
   */
  private static final int MINIMUM_FILES_SCANNED = 100;

  /** Every {@code java.time} type whose {@code now()} reads the ambient clock. */
  private static final String TIME_TYPES =
      "Instant|LocalDate|LocalDateTime|LocalTime|OffsetDateTime|OffsetTime|ZonedDateTime"
          + "|Year|YearMonth|MonthDay|Clock";

  private static final List<Rule> RULES =
      List.of(
          new Rule(
              "time-now",
              Pattern.compile("\\b(?:" + TIME_TYPES + ")\\s*(?:\\.\\s*now\\s*\\(|::\\s*now\\b)"),
              null),
          new Rule(
              "static-import-of-now",
              Pattern.compile(
                  "\\bimport\\s+static\\s[\\w.\\s]*\\.\\s*(?:now|currentTimeMillis)\\s*;"),
              null),
          new Rule(
              "ambient-clock-factory",
              Pattern.compile("\\bClock\\s*\\.\\s*(?!fixed\\b|offset\\b|class\\b)\\w+"),
              "src/main/java/com/reprise/config/JpaConfig.java"),
          new Rule(
              "current-time-millis",
              Pattern.compile("\\bSystem\\s*(?:\\.|::)\\s*currentTimeMillis\\b"),
              "src/main/java/com/reprise/common/util/UuidV7.java"),
          new Rule(
              "legacy-date",
              Pattern.compile("\\bnew\\s+(?:java\\s*\\.\\s*util\\s*\\.\\s*)?Date\\s*\\(\\s*\\)"),
              null),
          new Rule(
              "legacy-calendar",
              Pattern.compile("\\bCalendar\\s*\\.\\s*getInstance\\s*\\("),
              null));

  @Test
  void should_findNoAmbientClockRead_when_bothSourceTreesAreScanned() {
    // given: constraint 9 binds main and test sources alike, with the two pinned exemptions below
    List<Finding> findings = scanSourceTrees();

    // when
    List<String> violations =
        findings.stream().filter(finding -> !finding.isExempt()).map(Finding::describe).toList();

    // then
    assertThat(violations)
        .as("constraint 9: inject java.time.Clock and use clock.instant() instead")
        .isEmpty();
  }

  @Test
  void should_keepEveryDeclaredExemptionLive_when_sourcesAreScanned() {
    // given: an exemption that stops matching is a rename or a refactor the guard did not follow,
    // and leaving it declared would quietly widen the ban's blind spot
    List<Finding> findings = scanSourceTrees();

    // when
    List<String> exercised =
        findings.stream()
            .filter(Finding::isExempt)
            .map(Finding::ruleId)
            .distinct()
            .sorted()
            .toList();

    // then
    assertThat(exercised).containsExactlyElementsOf(declaredExemptions());
  }

  @Test
  void should_failLoudly_when_theScanRootsDoNotResolve() {
    // given / when / then: without this the guard would pass by finding nothing to look at
    assertThat(SOURCE_ROOTS).allSatisfy(root -> assertThat(root).isDirectory());
    assertThat(SOURCE_ROOTS.stream().mapToLong(root -> javaFilesUnder(root).size()).sum())
        .isGreaterThanOrEqualTo(MINIMUM_FILES_SCANNED);
  }

  @Test
  void should_stayGreen_when_theBannedTextAppearsOnlyInProse() {
    // given: the seven javadoc mentions and two SQL literals that live in this repository today,
    // reduced to their shapes so this stays true after those files are edited
    List<String> prose =
        List.of(
            "class A { /** never call {@code Instant.now()} */ int x; }",
            "class A { // Instant.now() is banned; use clock.instant()\n  int x; }",
            "class A { /* System.currentTimeMillis() and new Date() too */ int x; }",
            "class A { String sql = \"UPDATE t SET e = now() + interval '30 minutes'\"; }",
            "class A { String s = \"timestamp with time zone/NO/now()\"; }",
            "class A { String s = \"\"\"\n    SELECT now(), Instant.now();\n    \"\"\"; }",
            "class A { char c = '\"'; String s = \"// LocalDate.now()\"; }");

    // when / then
    prose.forEach(source -> assertThat(rulesFiredIn(source)).as(source).isEmpty());
  }

  @Test
  void should_flagEverySpelling_when_theCallIsRealCode() {
    // given
    List<String> calls =
        List.of(
            "class A { Instant i = Instant.now(); }",
            "class A { LocalDate d = LocalDate.now(); }",
            "class A { LocalDateTime d = LocalDateTime.now(ZoneId.of(\"UTC\")); }",
            "class A { ZonedDateTime z = ZonedDateTime.now(); }",
            "class A { OffsetDateTime o = OffsetDateTime.now(clock); }",
            "class A { Supplier<Instant> s = Instant::now; }",
            "import static java.time.Instant.now;\nclass A { Instant i = now(); }",
            "class A { long t = System.currentTimeMillis(); }",
            "class A { Date d = new java.util.Date(); }",
            "class A { Calendar c = Calendar.getInstance(); }",
            "class A { Clock c = Clock.systemDefaultZone(); }",
            "class A { Instant i = Instant.now(Clock.systemUTC()); }",
            "class A {\n  Instant i =\n      Instant\n          .now();\n}");

    // when / then
    calls.forEach(source -> assertThat(rulesFiredIn(source)).as(source).isNotEmpty());
  }

  @Test
  void should_stayGreen_when_timeIsTakenFromAnInjectedClockOrAMonotonicSource() {
    // given: a monotonic interval source names no instant, and Clock.fixed is how a test pins time
    List<String> permitted =
        List.of(
            "class A { Instant i = clock.instant(); }",
            "class A { LocalDate d = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC); }",
            "class A { long elapsed = System.nanoTime() - start; }",
            "class A { Ticker t = System::nanoTime; }",
            "class A { Clock c = Clock.fixed(NOW, ZoneOffset.UTC); }",
            "class A { Clock c = Clock.offset(base, Duration.ofHours(1)); }",
            "class A { Object b = context.getBean(Clock.class); }",
            "class A { Date d = Date.from(clock.instant()); }",
            "import java.time.Clock;\nclass A { private final Clock clock; }");

    // when / then
    permitted.forEach(source -> assertThat(rulesFiredIn(source)).as(source).isEmpty());
  }

  // --- scanning -------------------------------------------------------------------------------

  private static List<Finding> scanSourceTrees() {
    List<Path> files =
        SOURCE_ROOTS.stream().flatMap(root -> javaFilesUnder(root).stream()).toList();
    if (files.size() < MINIMUM_FILES_SCANNED) {
      throw new IllegalStateException(
          "the guard reached only %d files under %s; the scan roots are wrong and every assertion "
                  .formatted(files.size(), SOURCE_ROOTS)
              + "built on this scan would pass without checking anything");
    }
    return files.stream().flatMap(file -> findingsIn(relative(file), read(file)).stream()).toList();
  }

  private static List<Finding> findingsIn(String path, String source) {
    String code = codeOnly(source);
    List<Finding> findings = new ArrayList<>();
    for (Rule rule : RULES) {
      Matcher matcher = rule.pattern().matcher(code);
      while (matcher.find()) {
        findings.add(new Finding(path, lineOf(code, matcher.start()), rule, matcher.group()));
      }
    }
    return findings;
  }

  private static List<String> rulesFiredIn(String source) {
    return findingsIn("Synthetic.java", source).stream().map(Finding::ruleId).toList();
  }

  private static List<String> declaredExemptions() {
    return RULES.stream().filter(rule -> rule.exemptPath() != null).map(Rule::id).sorted().toList();
  }

  private static List<Path> javaFilesUnder(Path root) {
    try (Stream<Path> files = Files.walk(root)) {
      return files.filter(path -> path.toString().endsWith(".java")).sorted().toList();
    } catch (IOException e) {
      throw new UncheckedIOException("the guard could not walk " + root, e);
    }
  }

  private static String read(Path file) {
    try {
      return Files.readString(file);
    } catch (IOException e) {
      throw new UncheckedIOException("the guard could not read " + file, e);
    }
  }

  private static String relative(Path file) {
    return file.toString().replace('\\', '/');
  }

  private static int lineOf(String code, int offset) {
    return (int) code.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
  }

  // --- blanking comments and literals ---------------------------------------------------------

  /**
   * Replaces every comment, string literal, character literal and text block with spaces, keeping
   * newlines so reported line numbers stay true. Regions are recognised left to right, which is
   * what makes {@code "// not a comment"} a literal and {@code // "not a literal"} a comment.
   */
  private static String codeOnly(String source) {
    StringBuilder out = new StringBuilder(source.length());
    int index = 0;
    while (index < source.length()) {
      int end = nonCodeRegionEnd(source, index);
      if (end < 0) {
        out.append(source.charAt(index));
        index++;
      } else {
        blank(source, index, end, out);
        index = end;
      }
    }
    return out.toString();
  }

  /** The exclusive end of the non-code region starting at {@code start}, or -1 if code starts. */
  private static int nonCodeRegionEnd(String source, int start) {
    if (source.startsWith("//", start)) {
      int newline = source.indexOf('\n', start);
      return newline < 0 ? source.length() : newline;
    }
    if (source.startsWith("/*", start)) {
      return closingIndex(source, start + 2, "*/", false);
    }
    if (source.startsWith("\"\"\"", start)) {
      return closingIndex(source, start + 3, "\"\"\"", true);
    }
    if (source.charAt(start) == '"') {
      return closingIndex(source, start + 1, "\"", true);
    }
    if (source.charAt(start) == '\'') {
      return closingIndex(source, start + 1, "'", true);
    }
    return -1;
  }

  private static int closingIndex(String source, int from, String terminator, boolean escapes) {
    int index = from;
    while (index < source.length()) {
      if (escapes && source.charAt(index) == '\\') {
        index += 2;
        continue;
      }
      if (source.startsWith(terminator, index)) {
        return index + terminator.length();
      }
      index++;
    }
    return source.length();
  }

  private static void blank(String source, int from, int to, StringBuilder out) {
    for (int index = from; index < Math.min(to, source.length()); index++) {
      out.append(source.charAt(index) == '\n' ? '\n' : ' ');
    }
  }

  /**
   * One banned spelling. {@code exemptPath} is the full path, relative to the module, of the single
   * file allowed to match — never a bare file name, which would exempt any same-named file in any
   * package — or {@code null} when nothing may match.
   */
  private record Rule(String id, Pattern pattern, String exemptPath) {}

  private record Finding(String path, int line, Rule rule, String matched) {

    boolean isExempt() {
      return path.equals(rule.exemptPath());
    }

    String ruleId() {
      return rule.id();
    }

    String describe() {
      return "%s:%d  [%s]  %s".formatted(path, line, rule.id(), matched.trim());
    }
  }
}
