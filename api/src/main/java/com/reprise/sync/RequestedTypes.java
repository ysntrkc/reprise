package com.reprise.sync;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Reads the {@code types} query parameter of {@code GET /sync/pull}: the entity types the calling
 * client can actually mirror.
 *
 * <p>Absent or blank means every type, and has to. Every client built before this parameter existed
 * sends nothing, and a "narrow to what you named" reading of that would empty their feed on the
 * deploy that shipped it.
 *
 * <p><b>An unknown name is ignored, not rejected.</b> The parameter exists precisely because the
 * two ends of the protocol can differ, and the direction that matters most is the client being
 * <em>ahead</em>: a client naming a type this server has not grown yet is the normal state during a
 * rollout, and answering it with 400 would break sync for the one caller the negotiation is for.
 * That is a deliberate exception to this codebase's fail-fast rule on request input — the input is
 * not malformed, it is newer. The damage an unknown name could do is bounded by the enum: what
 * comes out of here is a set of real {@link SyncEntityType} values and nothing else, so no
 * attacker-supplied string reaches a query, a table name, or a handler lookup.
 *
 * <p>Note the asymmetry with the empty result. "Named nothing" is every type; "named only things
 * this server does not have" is <em>no</em> type. Collapsing the second into the first would hand a
 * client exactly the rows it has just said it cannot read, which is the failure this whole
 * parameter removes.
 */
final class RequestedTypes {

  private RequestedTypes() {}

  static Set<SyncEntityType> parse(String raw) {
    if (raw == null || raw.isBlank()) {
      return EnumSet.allOf(SyncEntityType.class);
    }

    Set<SyncEntityType> requested = EnumSet.noneOf(SyncEntityType.class);
    // -1 keeps trailing empties rather than dropping them, so "ROUTINE,," and "ROUTINE," parse the
    // same way as every other untidy list: the blank segments simply match no constant.
    for (String name : raw.split(",", -1)) {
      resolve(name.trim()).ifPresent(requested::add);
    }
    return requested;
  }

  /**
   * {@code valueOf} would throw, and a throw here is the 400 this class exists not to send. Matched
   * case-sensitively: the enum goes out uppercase on every other route, and accepting a second
   * spelling would quietly make the wire format two formats.
   */
  private static Optional<SyncEntityType> resolve(String name) {
    for (SyncEntityType type : SyncEntityType.values()) {
      if (type.name().equals(name)) {
        return Optional.of(type);
      }
    }
    return Optional.empty();
  }
}
