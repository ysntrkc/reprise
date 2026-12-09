package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Optional;
import java.util.Set;

/**
 * Checks a hand-written {@code toString()} against the record it belongs to.
 *
 * <p>Configuration records replace the generated renderer to keep credentials out of it, and that
 * trades one hazard for another: a component added later is simply absent from the format string,
 * and no test notices. The direction is safe — omission, never disclosure — so this is a
 * readability guard rather than a security one. It is a guard rather than a comment because a
 * comment is what the hazard was documented with before.
 */
final class RecordRendering {

  private RecordRendering() {}

  /**
   * Every component appears by name; the redacted ones appear by name and not by value.
   *
   * @param redacted component names whose value must not be printed. Named here rather than
   *     inferred, which is the point: classifying a new secret component is then a deliberate edit,
   *     and a component nobody classified is checked as an ordinary one.
   */
  static void assertRendersEveryComponent(Record value, Set<String> redacted) {
    String type = value.getClass().getSimpleName();
    String rendered = value.toString();
    assertThat(rendered).startsWith(type + "[");
    for (RecordComponent component : value.getClass().getRecordComponents()) {
      String name = component.getName();
      // Anchored on the separator, not matched as a substring. A bare contains("name=") lets a
      // component whose name is the suffix of another pass on that other's rendering — a future
      // `attempts` would be satisfied by the existing `clientAttempts=` and the guard would
      // report success for a component nobody printed. Both renderers follow the generated
      // record format, so a component is preceded by "[" or ", " and by nothing else.
      assertThat(rendered)
          .as("%s.toString() does not mention its component '%s'", type, name)
          .containsAnyOf("[" + name + "=", ", " + name + "=");
      if (redacted.contains(name)) {
        // A null component has no value to leak and no rendering to compare against, so there is
        // nothing to assert; that case has a test of its own in AuthPropertiesTest.
        valueOf(value, component)
            .ifPresent(
                secret ->
                    assertThat(rendered)
                        .as("%s.toString() prints the value of '%s'", type, name)
                        .doesNotContain(String.valueOf(secret)));
      }
    }
  }

  private static Optional<Object> valueOf(Record value, RecordComponent component) {
    try {
      return Optional.ofNullable(component.getAccessor().invoke(value));
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("cannot read " + component.getName(), e);
    }
  }
}
