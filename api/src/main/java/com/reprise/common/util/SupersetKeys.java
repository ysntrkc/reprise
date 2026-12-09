package com.reprise.common.util;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The {@code superset_group} adjacency rule over bare keys, shared by routines and sessions. */
public final class SupersetKeys {

  private SupersetKeys() {}

  /** Each key where an adjacent entry shares it, else {@code null}, aligned with the input. */
  public static List<UUID> cleared(List<UUID> groups) {
    List<UUID> result = new ArrayList<>(groups.size());
    for (int index = 0; index < groups.size(); index++) {
      UUID group = groups.get(index);
      result.add(group != null && sharedWithNeighbour(groups, index, group) ? group : null);
    }
    return result;
  }

  private static boolean sharedWithNeighbour(List<UUID> groups, int index, UUID group) {
    return (index > 0 && group.equals(groups.get(index - 1)))
        || (index + 1 < groups.size() && group.equals(groups.get(index + 1)));
  }
}
