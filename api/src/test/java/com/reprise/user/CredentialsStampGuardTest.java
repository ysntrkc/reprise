package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Guards the one rule that {@link CredentialsChangeRecorder} exists to enforce and that the type
 * system can only half enforce: <b>{@code users.credentials_changed_at} is written in exactly one
 * place, and that place also arranges the cache eviction.</b>
 *
 * <p>{@code User.setCredentialsChangedAt} is {@code @Setter(AccessLevel.PACKAGE)}, which makes the
 * mistake a compile error from {@code com.reprise.auth} — where two of the three stamping paths
 * live — and {@code PACKAGE} is the tightest access Lombok can give while the tracker still needs
 * the setter. It does nothing about the third: {@code UserService} is in {@code com.reprise.user},
 * so the same line compiles there, and it is the likeliest file for a fourth stamping path to be
 * added to. Nothing in Java closes that gap — a field one class in a package may set and another
 * may not does not exist — so the remaining half is closed here, at the build, rather than by a
 * javadoc line asking nicely.
 *
 * <p>A stamp written without the eviction fails silently and in the worst direction: the password
 * changes, the refresh tokens are swept, and every access token issued before the change goes on
 * being accepted against a cached value the row no longer holds.
 *
 * <p>Deliberately a source scan and not reflection or a call graph: what has to be true is a
 * property of the code as written, one grep wide, and anything cleverer would be harder to read
 * than the rule it defends. Two limits follow from that, both measured rather than supposed:
 *
 * <ul>
 *   <li>It matches <b>text, not code, in both directions</b>. A main file that merely names the
 *       setter in a comment fails this test, which is an unwritten rule on prose that nobody signed
 *       up for — say {@code credentials_changed_at} or "the setter" in a javadoc instead, as {@code
 *       User} does. Symmetrically, the "expected writer is found" half is satisfied by prose in the
 *       tracker, so the one rename that could pass vacuously is one that leaves the old spelling in
 *       the tracker's own comments while moving the real write elsewhere.
 *   <li>It cannot see a write that never calls the setter. A {@code @Modifying @Query("UPDATE User
 *       u SET u.credentialsChangedAt = …")} or a native {@code UPDATE users} walks past both the
 *       package-private setter and this scan — the same family of hole as the bulk {@code DELETE}
 *       that {@code CachingCredentialsChangeTracker} names on the read side. Nothing in {@code
 *       UserRepository} writes today; a modifying query that did would owe the eviction by hand.
 * </ul>
 */
class CredentialsStampGuardTest {

  private static final Path MAIN_SOURCES = Path.of("src/main/java/com/reprise");

  private static final String THE_WRITE = "setCredentialsChangedAt(";

  @Test
  void should_writeTheCredentialStampInOnePlaceOnly_when_mainSourcesAreScanned() {
    // given: the tracker is the only writer, because it is the only place that also registers the
    // eviction. Any other file here is a stamp whose cached copy nobody drops.
    assertThat(MAIN_SOURCES)
        .as("the scan must actually reach the sources, or this test passes vacuously")
        .isDirectory();

    // when
    List<String> writers = filesContaining();

    // then: the message carries the rule, because the assertion cannot. A bare containsExactly
    // over file names says "expected [Tracker] but was [Tracker, Thing]" and leaves whoever
    // reads it to work out both what Thing did wrong and — the case this will actually be hit
    // by — that merely *naming* the setter in a comment is enough to land here.
    assertThat(writers)
        .as(
            "%s must be written in one place only, because that place also registers the cache"
                + " eviction; a second writer leaves every access token being checked against a"
                + " value the row no longer holds. This matches text, not code, so a main source"
                + " that only names the setter in a comment fails too — say"
                + " credentials_changed_at instead, as User.java does.",
            THE_WRITE)
        .containsExactly("CachingCredentialsChangeTracker.java");
  }

  private List<String> filesContaining() {
    try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
      return files
          .filter(path -> path.toString().endsWith(".java"))
          .filter(CredentialsStampGuardTest::writesTheStamp)
          .map(path -> path.getFileName().toString())
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static boolean writesTheStamp(Path file) {
    try {
      return Files.readString(file).contains(THE_WRITE);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
